package com.jobos.discovery.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jobos.common.exception.AuthException;
import com.jobos.discovery.apify.ApifyClient;
import com.jobos.discovery.apify.ApifyException;
import com.jobos.discovery.apify.ApifyRun;
import com.jobos.discovery.dto.DiscoveryRunResponse;
import com.jobos.discovery.entity.DiscoveryRun;
import com.jobos.discovery.entity.DiscoverySource;
import com.jobos.discovery.normalize.FieldMappingDetector;
import com.jobos.discovery.normalize.JobItemMapper;
import com.jobos.discovery.normalize.NormalizedJob;
import com.jobos.discovery.properties.ApifyProperties;
import com.jobos.discovery.repository.DiscoveryRunRepository;
import com.jobos.discovery.repository.DiscoverySourceRepository;
import com.jobos.jobs.service.JobMatchingService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Runs each user's actor with that user's encrypted Apify token; the platform owns no shared actor credential. */
@Service
@Slf4j
public class DiscoveryExecutionService {

    private static final List<DiscoveryRun.Status> ACTIVE = List.of(
            DiscoveryRun.Status.REQUESTED, DiscoveryRun.Status.RUNNING, DiscoveryRun.Status.FETCHING);

    private final DiscoverySourceRepository sourceRepository;
    private final DiscoveryRunRepository runRepository;
    private final ApifyCredentialService credentialService;
    private final ApifyClient apifyClient;
    private final ApifyProperties properties;
    private final DiscoveredJobImporter importer;
    private final JobMatchingService jobMatchingService;
    private final TaskExecutor taskExecutor;
    private final TransactionTemplate checkpoints;
    private final Set<UUID> scheduled = ConcurrentHashMap.newKeySet();

    public DiscoveryExecutionService(
            DiscoverySourceRepository sourceRepository,
            DiscoveryRunRepository runRepository,
            ApifyCredentialService credentialService,
            ApifyClient apifyClient,
            ApifyProperties properties,
            DiscoveredJobImporter importer,
            JobMatchingService jobMatchingService,
            @Qualifier("discoveryTaskExecutor") TaskExecutor taskExecutor,
            PlatformTransactionManager transactions) {
        this.sourceRepository = sourceRepository;
        this.runRepository = runRepository;
        this.credentialService = credentialService;
        this.apifyClient = apifyClient;
        this.properties = properties;
        this.importer = importer;
        this.jobMatchingService = jobMatchingService;
        this.taskExecutor = taskExecutor;
        this.checkpoints = new TransactionTemplate(transactions);
        this.checkpoints.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional
    public DiscoveryRunResponse requestRun(UUID userId, UUID sourceId, boolean preview) {
        return requestRun(userId, sourceId, preview, false);
    }

    @Transactional
    public DiscoveryRunResponse requestRun(UUID userId, UUID sourceId, boolean preview, boolean validateBeforeImport) {
        DiscoverySource source = sourceRepository.lockOwnedSource(sourceId, userId)
                .orElseThrow(() -> new AuthException("SOURCE_NOT_FOUND", "Source not found"));
        if (!credentialService.isConnected(userId)) {
            throw new AuthException("APIFY_NOT_CONNECTED", "Connect your own Apify account before running a source.");
        }
        if (!preview && !validateBeforeImport && source.getPreviewedAt() == null) {
            throw new AuthException("SOURCE_PREVIEW_REQUIRED", "Preview this source successfully before importing jobs.");
        }
        if (!preview && source.getPortal().needsAcknowledgement() && source.getAcknowledgedAt() == null) {
            throw new AuthException("PORTAL_ACK_REQUIRED", "Review and acknowledge this portal's terms before importing jobs.");
        }
        if (runRepository.countBySourceIdAndUserIdAndStatusIn(sourceId, userId, ACTIVE) > 0) {
            throw new AuthException("SOURCE_ALREADY_RUNNING", "This source already has an active run.");
        }

        Instant now = Instant.now();
        DiscoveryRun run;
        try {
            run = runRepository.saveAndFlush(DiscoveryRun.builder()
                    .sourceId(sourceId).userId(userId).status(DiscoveryRun.Status.REQUESTED)
                    .preview(preview).validateBeforeImport(validateBeforeImport).createdAt(now).nextActionAt(now).build());
        } catch (DataIntegrityViolationException e) {
            // The partial unique index is the final guard if two requests race past the count check.
            throw new AuthException("SOURCE_ALREADY_RUNNING", "This source already has an active run.");
        }
        source.setLastRunAt(now);
        source.setLastRunStatus("REQUESTED");
        source.setUpdatedAt(now);
        sourceRepository.save(source);
        UUID runId = run.getId();
        Runnable launch = () -> dispatch(runId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { launch.run(); }
            });
        } else {
            launch.run();
        }
        return DiscoveryRunResponse.from(run);
    }

    @Transactional(readOnly = true)
    public List<DiscoveryRunResponse> recentRuns(UUID userId, UUID sourceId) {
        sourceRepository.findByIdAndUserId(sourceId, userId)
                .orElseThrow(() -> new AuthException("SOURCE_NOT_FOUND", "Source not found"));
        return runRepository.findTop20BySourceIdAndUserIdOrderByCreatedAtDesc(sourceId, userId)
                .stream().map(DiscoveryRunResponse::from).toList();
    }

    @Scheduled(fixedDelayString = "${jobos.discovery.work-poll-ms:5000}", initialDelay = 5000)
    public void resumeDueWork() {
        runRepository.findRunnableIds().forEach(this::dispatch);
    }

    private void dispatch(UUID runId) {
        if (!scheduled.add(runId)) return;
        try {
            taskExecutor.execute(() -> {
                try {
                    execute(runId);
                } catch (RuntimeException failure) {
                    log.error("Could not advance discovery run {}. The scheduler will retry.", runId, failure);
                } finally {
                    scheduled.remove(runId);
                }
            });
        } catch (TaskRejectedException busy) {
            // The durable row remains due when worker capacity becomes available.
            scheduled.remove(runId);
        }
    }

    /** Returns an import already in progress, or starts the next import at the configured interval. */
    @Transactional
    public java.util.Optional<UUID> requestDueImport(UUID userId, UUID sourceId, Instant now) {
        var owned = sourceRepository.lockOwnedSource(sourceId, userId);
        if (owned.isEmpty() || !owned.get().isEnabled()) return java.util.Optional.empty();
        var source = owned.get();
        var latest = runRepository.findTop20BySourceIdAndUserIdOrderByCreatedAtDesc(sourceId, userId);
        for (var run : latest) {
            if (run.getStatus().isActive()) {
                return run.isPreview() ? java.util.Optional.empty() : java.util.Optional.of(run.getId());
            }
            if (!run.isPreview() && run.getStatus() == DiscoveryRun.Status.SUCCEEDED
                    && (run.getScoringStatus() == DiscoveryRun.ScoringStatus.PENDING
                    || run.getScoringStatus() == DiscoveryRun.ScoringStatus.RUNNING)
                    && run.getFinishedAt() != null && run.getFinishedAt().isAfter(now.minus(Duration.ofHours(2)))) {
                return java.util.Optional.of(run.getId());
            }
        }
        if (source.getLastRunAt() != null && source.getLastRunAt().plus(Duration.ofMinutes(source.getIntervalMinutes())).isAfter(now)) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(requestRun(userId, sourceId, false).id());
    }

    private void execute(UUID runId) {
        DiscoveryRun launching = checkpoints.execute(status -> {
            var run = runRepository.tryLock(runId).orElse(null);
            if (run == null || run.getNextActionAt().isAfter(Instant.now())
                    || run.getStatus() != DiscoveryRun.Status.REQUESTED) {
                return null;
            }

            // Commit this fence before contacting Apify. After an interrupted POST with no
            // remote ID, the server cannot distinguish a lost response from a missed request.
            Instant now = Instant.now();
            run.setStartedAt(now);
            run.setStatus(DiscoveryRun.Status.RUNNING);
            run.setNextActionAt(now.plusSeconds(properties.getTimeoutSeconds() + 30L));
            runRepository.save(run);
            return run;
        });

        ApifyRun initial = null;
        if (launching != null) {
            try {
                var source = sourceRepository.findById(launching.getSourceId()).orElseThrow();
                String token = credentialService.token(launching.getUserId());
                initial = apifyClient.startRun(token, source.getActorId(), source.getInputJson(), itemLimit(launching, source));
            } catch (RuntimeException failure) {
                failActiveRun(runId, "Apify actor start could not be confirmed. Check your Apify runs before retrying. "
                        + safe(failure.getMessage(), "No provider detail was available."));
                return;
            }
            ApifyRun accepted = initial;
            checkpoints.executeWithoutResult(status -> runRepository.lockForCheckpoint(runId).ifPresent(run -> {
                if (!run.getStatus().isActive()) return;
                run.setApifyRunId(accepted.id());
                run.setDatasetId(accepted.datasetId());
                run.setNextActionAt(Instant.now());
                setCost(run, accepted.costUsd());
                runRepository.save(run);
            }));
        }

        ApifyRun accepted = initial;
        try {
            checkpoints.executeWithoutResult(status -> runRepository.tryLock(runId).ifPresent(run -> {
                if (!run.getStatus().isActive() || run.getNextActionAt().isAfter(Instant.now())) return;
                advanceImport(run, accepted);
            }));
        } catch (RuntimeException failure) {
            failActiveRun(runId, safe(failure.getMessage(), "Discovery run failed"));
            return;
        }

        try {
            checkpoints.executeWithoutResult(status -> runRepository.tryLock(runId).filter(this::scoringPending)
                    .ifPresent(this::updateScoringOutcome));
        } catch (RuntimeException failure) {
            log.error("Automatic scoring failed for discovery run {}", runId, failure);
            checkpoints.executeWithoutResult(status -> runRepository.tryLock(runId).filter(this::scoringPending).ifPresent(run -> {
                run.setScoringStatus(DiscoveryRun.ScoringStatus.FAILED);
                run.setScoringError("Automatic ATS scoring failed. Check your active master resume and AI provider settings, then retry scoring from Jobs.");
                runRepository.save(run);
            }));
        }
    }

    private void failActiveRun(UUID runId, String reason) {
        log.warn("Discovery run {}: {}", runId, reason);
        checkpoints.executeWithoutResult(status -> runRepository.tryLock(runId).ifPresent(run -> {
            if (!run.getStatus().isActive()) return;
            finish(run, DiscoveryRun.Status.FAILED, reason);
            sourceRepository.findById(run.getSourceId()).ifPresent(source -> updateSourceStatus(source, "FAILED"));
        }));
    }

    private void advanceImport(DiscoveryRun run, ApifyRun initial) {
        if (run.getStatus() == DiscoveryRun.Status.REQUESTED) return;
        DiscoverySource source = sourceRepository.findById(run.getSourceId()).orElseThrow();
        if (run.getApifyRunId() == null) {
            finish(run, DiscoveryRun.Status.FAILED, "Apify did not confirm the actor start. Check your Apify runs before retrying.");
            updateSourceStatus(source, "FAILED");
            return;
        }
        String token = credentialService.token(run.getUserId());
        var started = run.getStartedAt() == null ? run.getCreatedAt() : run.getStartedAt();
        Instant deadline = started.plusSeconds(properties.getRunTimeoutSeconds() + 30L);
        ApifyRun actorRun;
        try {
            actorRun = initial != null ? initial : apifyClient.getRun(token, run.getApifyRunId());
        } catch (ApifyException failure) {
            if (Instant.now().isBefore(deadline) && switch (failure.getKind()) {
                case TIMEOUT, UNREACHABLE, PROVIDER_ERROR -> true;
                default -> false;
            }) {
                deferPoll(run, 15);
                return;
            }
            throw failure;
        }
        setCost(run, actorRun.costUsd());
        if (!actorRun.isTerminal()) {
            if (Instant.now().isBefore(deadline)) {
                deferPoll(run, 5);
                return;
            }
            try { apifyClient.abortRun(token, actorRun.id()); }
            catch (ApifyException failure) { log.warn("Could not confirm abort for discovery run {}", run.getId()); }
            finish(run, DiscoveryRun.Status.TIMED_OUT, "Actor run exceeded the configured timeout");
            updateSourceStatus(source, "TIMED_OUT");
            return;
        }
        if (!actorRun.succeeded()) {
            finish(run, "TIMED-OUT".equals(actorRun.status()) ? DiscoveryRun.Status.TIMED_OUT :
                    "ABORTED".equals(actorRun.status()) ? DiscoveryRun.Status.ABORTED : DiscoveryRun.Status.FAILED,
                    safe(actorRun.message(), "Apify actor finished with status " + actorRun.status()));
            updateSourceStatus(source, run.getStatus().name());
            return;
        }
        if (actorRun.datasetId() == null || actorRun.datasetId().isBlank()) {
            throw new IllegalStateException("Apify run succeeded without a dataset id");
        }

        run.setStatus(DiscoveryRun.Status.FETCHING);
        run.setDatasetId(actorRun.datasetId());
        runRepository.save(run);
        List<JsonNode> items = fetchAll(token, actorRun.datasetId(),
                itemLimit(run, source));
        run.setItemsFetched(items.size());

        if (run.isPreview() || run.isValidateBeforeImport()) {
            int usable = 0;
            int skipped = 0;
            Map<String, Integer> skipReasons = new LinkedHashMap<>();
            ArrayNode previewItems = JsonNodeFactory.instance.arrayNode();
            for (int index = 0; index < items.size(); index++) {
                JsonNode item = items.get(index);
                JobItemMapper.Result result = JobItemMapper.map(item, source.getFieldMapping());
                String reason = result.skipReason();
                if (!result.skipped()) {
                    reason = DiscoveredJobImporter.exclusionReason(source, result.job(), Instant.now());
                }
                if (reason == null) {
                    usable++;
                } else {
                    skipped++;
                    skipReasons.merge(reason, 1, Integer::sum);
                }
                if (index < 20) previewItems.add(previewItem(index + 1, item, result.job(), reason));
            }
            run.setItemsValid(usable);
            run.setItemsSkipped(skipped);
            run.setSkipReasons(integerMap(skipReasons));
            run.setFieldMappingSuggestions(mappingSuggestions(FieldMappingDetector.suggest(items)));
            run.setPreviewItems(previewItems);
            if (usable > 0) {
                source.setPreviewedAt(Instant.now());
                source.setLastRunStatus("PREVIEW_OK");
            } else {
                source.setLastRunStatus("PREVIEW_NO_VALID_JOBS");
            }
            source.setUpdatedAt(Instant.now());
            sourceRepository.save(source);
            if (run.isValidateBeforeImport() && usable == 0) {
                finish(run, DiscoveryRun.Status.FAILED, "Preview found no usable jobs. Review the titles, employer boards and field mapping.");
                return;
            }
        }
        if (!run.isPreview()) {
            ImportResult result = importer.importItems(source, items);
            run.setItemsValid(result.created() + result.duplicates());
            run.setItemsSkipped(result.skipped());
            run.setJobsCreated(result.created());
            run.setJobsDuplicate(result.duplicates());
            run.setScoringStatus(DiscoveryRun.ScoringStatus.PENDING);
            run.setSkipReasons(integerMap(result.skipReasons()));
            run.setDuplicateReasons(integerMap(result.duplicateReasons()));
            source.setLastRunStatus("SUCCEEDED");
            source.setUpdatedAt(Instant.now());
            sourceRepository.save(source);
        }
        run.setStatus(DiscoveryRun.Status.SUCCEEDED);
        run.setFinishedAt(Instant.now());
        run.setNextActionAt(run.getFinishedAt());
        runRepository.save(run);
    }

    private void deferPoll(DiscoveryRun run, long seconds) {
        run.setNextActionAt(Instant.now().plusSeconds(seconds));
        runRepository.save(run);
    }

    private int itemLimit(DiscoveryRun run, DiscoverySource source) {
        return run.isPreview() ? Math.min(20, source.getMaxItems()) : source.getMaxItems();
    }

    private boolean scoringPending(DiscoveryRun run) {
        return run.getStatus() == DiscoveryRun.Status.SUCCEEDED
                && (run.getScoringStatus() == DiscoveryRun.ScoringStatus.PENDING
                    || run.getScoringStatus() == DiscoveryRun.ScoringStatus.RUNNING);
    }

    private void updateScoringOutcome(DiscoveryRun run) {
        if (!jobMatchingService.hasActiveMasterResume(run.getUserId())) {
            run.setScoringStatus(DiscoveryRun.ScoringStatus.SKIPPED_NO_MASTER_RESUME);
            run.setScoringError("Upload and activate a master resume to score discovered jobs.");
        } else {
            run.setScoredJobs(jobMatchingService.scoreNewJobsForUser(run.getUserId()));
            run.setScoringStatus(DiscoveryRun.ScoringStatus.COMPLETED);
            run.setScoringError(null);
        }
        runRepository.save(run);
    }

    private List<JsonNode> fetchAll(String token, String datasetId, int maxItems) {
        List<JsonNode> all = new ArrayList<>();
        int offset = 0;
        while (offset < maxItems) {
            int limit = Math.min(properties.getPageSize(), maxItems - offset);
            List<JsonNode> page = apifyClient.fetchItems(token, datasetId, offset, limit);
            if (page.isEmpty()) break;
            all.addAll(page);
            offset += page.size();
            if (page.size() < limit) break;
        }
        return all;
    }

    private void setCost(DiscoveryRun run, Double cost) {
        if (cost != null && Double.isFinite(cost) && cost >= 0) run.setCostUsd(BigDecimal.valueOf(cost));
    }

    private ObjectNode integerMap(Map<String, Integer> values) {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        values.forEach(node::put);
        return node;
    }

    private ObjectNode mappingSuggestions(Map<String, FieldMappingDetector.Suggestion> suggestions) {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        suggestions.forEach((target, suggestion) -> {
            ObjectNode value = node.putObject(target);
            value.put("path", suggestion.path());
            value.put("confidence", suggestion.confidence());
        });
        return node;
    }

    private ObjectNode previewItem(int index, JsonNode raw, NormalizedJob job, String skipReason) {
        ObjectNode item = JsonNodeFactory.instance.objectNode();
        item.put("index", index);
        if (raw == null) {
            item.putNull("raw");
        } else if (raw.toString().length() <= 10_000) {
            item.set("raw", raw);
        } else {
            ObjectNode truncated = item.putObject("raw");
            truncated.put("truncated", true);
            truncated.put("originalChars", raw.toString().length());
            truncated.put("sample", raw.toString().substring(0, 10_000));
        }
        if (job != null) {
            ObjectNode mapped = item.putObject("mapped");
            mapped.put("sourceJobId", job.sourceJobId());
            mapped.put("title", job.title());
            mapped.put("company", job.company());
            if (job.location() != null) mapped.put("location", job.location());
            mapped.put("description", job.description().length() > 2_000
                    ? job.description().substring(0, 2_000) + "…" : job.description());
            mapped.put("applyUrl", job.applyUrl());
            if (job.postedAt() != null) mapped.put("postedAt", job.postedAt().toString());
            if (job.remoteType() != null) mapped.put("remoteType", job.remoteType().name());
            if (job.salaryText() != null) mapped.put("salary", job.salaryText());
        }
        if (skipReason == null) {
            item.putNull("skipReason");
            item.putNull("skipMessage");
        } else {
            item.put("skipReason", skipReason);
            item.put("skipMessage", JobItemMapper.skipMessage(skipReason));
        }
        return item;
    }

    private void finish(DiscoveryRun run, DiscoveryRun.Status status, String error) {
        run.setStatus(status);
        run.setError(safe(error, null));
        run.setFinishedAt(Instant.now());
        runRepository.save(run);
    }

    private void updateSourceStatus(DiscoverySource source, String status) {
        source.setLastRunStatus(status);
        source.setUpdatedAt(Instant.now());
        sourceRepository.save(source);
    }

    private String safe(String message, String fallback) {
        String value = message == null || message.isBlank() ? fallback : message;
        if (value == null) return null;
        value = value.replaceAll("(?i)(token|api[_ -]?key)=\\S+", "$1=[redacted]");
        return value.length() > 490 ? value.substring(0, 490) : value;
    }
}
