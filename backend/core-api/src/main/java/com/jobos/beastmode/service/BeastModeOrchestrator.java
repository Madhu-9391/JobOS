package com.jobos.beastmode.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.auth.entity.User;
import com.jobos.auth.repository.UserRepository;
import com.jobos.beastmode.dto.BeastModeConfig;
import com.jobos.beastmode.entity.BeastModeRun;
import com.jobos.beastmode.messaging.TailorAndApplyMessage;
import com.jobos.beastmode.repository.BeastModeRunRepository;
import com.jobos.common.exception.AuthException;
import com.jobos.beastmode.outbox.BeastModeOutboxEvent;
import com.jobos.beastmode.outbox.BeastModeOutboxRepository;
import com.jobos.jobs.entity.JobMatch;
import com.jobos.discovery.entity.DiscoveryRun;
import com.jobos.jobs.repository.JobMatchRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/**
 * This is the Saga coordinator described in SAD §7: it does NOT do the tailoring/applying
 * itself (that's the resume-tailor agent, over RabbitMQ — see ResumeTailorAgentListener).
 * Its only job is: find candidates, apply guardrails (threshold, daily cap), claim them
 * (beastModeRunId) so a duplicate scheduler tick can't double-queue, and write one outbox event
 * per candidate. Everything downstream is asynchronous and retried from the durable outbox.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class BeastModeOrchestrator {

    private final UserRepository userRepository;
    private final JobMatchRepository jobMatchRepository;
    private final BeastModeRunRepository beastModeRunRepository;
    private final BeastModeOutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final com.jobos.common.metrics.MetricsService metricsService;
    private final com.jobos.notification.service.NotificationService notificationService;
    private final BeastModeRunProgressService runProgressService;

    private final com.jobos.discovery.repository.DiscoveryRunRepository discoveryRuns;

    @Transactional
    public BeastModeRun triggerRun(UUID userId, BeastModeConfig runConfig,
                                   List<UUID> imports, List<UUID> failedSources) {
        User user = userRepository.findActiveByIdForUpdate(userId)
                .orElseThrow(() -> new AuthException("USER_NOT_FOUND", "User not found: " + userId));

        var waiting = beastModeRunRepository.findFirstByUserIdAndStatus(userId, BeastModeRun.Status.DISCOVERING);
        if (waiting.isPresent()) return waiting.get();

        BeastModeConfig config = runConfig != null ? runConfig : BeastModeConfig.fromStored(user.getBeastModeConfig());
        var startupErrors = objectMapper.createArrayNode();
        for (UUID sourceId : failedSources) {
            startupErrors.addObject().put("sourceId", sourceId.toString())
                    .put("error", "Discovery source " + sourceId + " could not start. Check the connection and source settings.");
        }
        BeastModeRun run = BeastModeRun.builder()
                .userId(userId)
                .status(imports.isEmpty() ? BeastModeRun.Status.RUNNING : BeastModeRun.Status.DISCOVERING)
                .discoveryRunIds(imports.toArray(UUID[]::new))
                .configSnapshot(objectMapper.valueToTree(config))
                .errors(startupErrors)
                .startedAt(Instant.now())
                .build();
        run = beastModeRunRepository.save(run);
        metricsService.recordBeastModeRun();

        return imports.isEmpty() ? queueCandidates(run, config) : run;
    }

    @Transactional
    public void resumeAfterDiscovery(UUID userId, UUID runId) {
        if (userRepository.findActiveByIdForUpdate(userId).isEmpty()) return;
        var run = beastModeRunRepository.findByIdForUpdate(runId).orElse(null);
        if (run == null || !run.getUserId().equals(userId) || run.getStatus() != BeastModeRun.Status.DISCOVERING) return;
        var errors = objectMapper.createArrayNode();
        if (run.getErrors() != null && run.getErrors().isArray()) run.getErrors().forEach(errors::add);
        for (var id : run.getDiscoveryRunIds()) {
            var imported = discoveryRuns.findByIdAndUserId(id, userId).orElse(null);
            if (imported != null && imported.getStatus().isActive()) return;
            if (imported != null && imported.getStatus() == DiscoveryRun.Status.SUCCEEDED) {
                var scoring = imported.getScoringStatus();
                if (scoring == DiscoveryRun.ScoringStatus.COMPLETED) continue;
                if ((scoring == DiscoveryRun.ScoringStatus.PENDING
                        || scoring == DiscoveryRun.ScoringStatus.RUNNING)
                        && imported.getFinishedAt() != null
                        && imported.getFinishedAt().isAfter(Instant.now().minus(Duration.ofHours(2)))) return;
            }
            String detail = imported == null ? "Import record unavailable" :
                    imported.getError() != null ? imported.getError() :
                    imported.getScoringError() != null ? imported.getScoringError() : "Import or scoring did not complete";
            errors.addObject().put("discoveryRunId", id.toString()).put("error", detail);
        }
        run.setErrors(errors);
        run.setStatus(BeastModeRun.Status.RUNNING);
        queueCandidates(run, BeastModeConfig.fromStored(run.getConfigSnapshot()));
    }

    private BeastModeRun queueCandidates(BeastModeRun run, BeastModeConfig config) {
        UUID userId = run.getUserId();
        run.setQueuedAt(Instant.now());
        List<JobMatch> candidates = jobMatchRepository
                .findEligibleBeastModeCandidates(
                        userId, JobMatch.Status.NEW, config.atsThreshold());

        run.setJobsScanned(candidates.size());

        int queued = 0;
        UUID currentRunId = run.getId();
        Instant utcDayStart = LocalDate.now(ZoneOffset.UTC).atStartOfDay().toInstant(ZoneOffset.UTC);
        int alreadyQueuedToday = beastModeRunRepository
                .findQueuedSince(userId, utcDayStart).stream()
                .filter(existing -> !existing.getId().equals(currentRunId))
                .mapToInt(BeastModeRun::getJobsQueuedForTailoring)
                .sum();
        int remainingCapacity = Math.max(0, config.maxApplicationsPerDay() - alreadyQueuedToday);

        for (JobMatch match : candidates) {
            if (remainingCapacity <= 0) {
                log.info("Beast Mode daily processing cap ({}) reached for user {} — stopping this run",
                        config.maxApplicationsPerDay(), userId);
                break;
            }

            // Claim it immediately so a concurrent/duplicate trigger can't also pick it up.
            match.setBeastModeRunId(run.getId());
            match.setBeastModeProcessingStartedAt(null);
            match.setBeastModeProcessingAttempts(0);
            jobMatchRepository.save(match);

            TailorAndApplyMessage message = new TailorAndApplyMessage(
                    UUID.randomUUID(), userId, match.getJobId(), run.getId());

            try {
                outboxRepository.save(BeastModeOutboxEvent.builder()
                        .eventType("RESUME_TAILOR_REQUESTED")
                        .payload(objectMapper.writeValueAsString(message))
                        .createdAt(Instant.now())
                        .nextAttemptAt(Instant.now())
                        .attempts(0)
                        .build());
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                throw new IllegalStateException("Could not serialize Beast Mode work item", e);
            }

            queued++;
            remainingCapacity--;
        }

        run.setJobsQueuedForTailoring(queued);
        if (queued == 0) {
            boolean failed = run.getErrors() != null && !run.getErrors().isEmpty();
            run.setStatus(failed ? BeastModeRun.Status.FAILED : BeastModeRun.Status.COMPLETED);
            run.setFinishedAt(Instant.now());
            notificationService.create(userId, failed ? "BEAST_MODE_FAILED" : "BEAST_MODE_COMPLETE",
                    failed ? "Beast Mode discovery needs attention" : "Beast Mode finished",
                    failed ? "A discovery source failed and no eligible jobs were queued. Review run details." :
                    "No eligible jobs were queued. Review your filters, ATS threshold, or daily limit.",
                    "/beast-mode");
        }
        beastModeRunRepository.save(run);

        // Claims and outbox rows commit together. A separate scheduled publisher handles
        // RabbitMQ delivery and retry; the consumer treats already-processed matches as a no-op.
        log.info("Beast Mode run {} for user {}: {} candidates scanned, {} queued for tailoring",
                run.getId(), userId, candidates.size(), queued);

        return run;
    }

    /** Expired claims may have executed externally. Quarantine rather than replay. */
    @Scheduled(fixedDelayString = "${jobos.beast-mode.processing-recovery-interval-ms:60000}", initialDelay = 60000)
    @Transactional
    public void recoverStaleProcessing() {
        Instant cutoff = Instant.now().minus(Duration.ofMinutes(30));
        List<JobMatch> stale = jobMatchRepository.findByStatusAndBeastModeProcessingStartedAtBefore(
                JobMatch.Status.PROCESSING, cutoff);
        for (JobMatch match : stale) {
            UUID runId = match.getBeastModeRunId();
            UUID jobId = match.getJobId();
            if (runId != null && jobMatchRepository.recoverPreSideEffectClaim(match.getId(), cutoff) == 1) {
                try {
                    outboxRepository.save(BeastModeOutboxEvent.builder()
                            .eventType("RESUME_TAILOR_REQUESTED")
                            .payload(objectMapper.writeValueAsString(new TailorAndApplyMessage(UUID.randomUUID(), match.getUserId(), jobId, runId)))
                            .createdAt(Instant.now()).nextAttemptAt(Instant.now()).attempts(0).build());
                } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                    throw new IllegalStateException("Could not serialize recovered work", e);
                }
                continue;
            }
            if (jobMatchRepository.quarantineStaleProcessing(match.getId(), cutoff) != 1) continue;
            if (runId != null) {
                runProgressService.appendError(runId, jobId,
                        "Worker claim expired; verify portal and outreach outcomes before retrying.");
                runProgressService.completeIfFinished(runId);
            }
        }
    }

}
