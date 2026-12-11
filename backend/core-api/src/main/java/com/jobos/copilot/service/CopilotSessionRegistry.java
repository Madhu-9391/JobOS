package com.jobos.copilot.service;

import com.jobos.application.service.ApplicationService;
import com.jobos.common.exception.AuthException;
import com.jobos.copilot.entity.ApplicationCopilotSession;
import com.jobos.copilot.dto.AutomationSessionResponse;
import com.jobos.copilot.repository.ApplicationCopilotSessionRepository;
import com.jobos.jobs.entity.JobMatch;
import com.jobos.jobs.repository.JobMatchRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** Durable ownership and lifecycle transitions for Application Copilot sessions. */
@Service
@RequiredArgsConstructor
public class CopilotSessionRegistry {

    // Keep aligned with automation/src/browserSessionManager.ts SESSION_TTL_MS.
    private static final long LIVE_BROWSER_SESSION_MINUTES = 10;
    private final ApplicationCopilotSessionRepository sessionRepository;
    private final ApplicationService applicationService;
    private final JobMatchRepository jobMatchRepository;
    private final com.jobos.application.service.PostApplicationWorkflow postApplicationWorkflow;

    public record SessionOwner(UUID userId, UUID jobId, UUID resumeId) { }

    @Transactional
    public void register(UUID userId, UUID jobId, UUID resumeId, AutomationSessionResponse response,
                         boolean autoSubmitEnabled) {
        String sessionId = response.id();
        long createdAtEpochMillis = response.createdAt();
        Instant createdAt = createdAtEpochMillis > 0 ? Instant.ofEpochMilli(createdAtEpochMillis) : Instant.now();
        sessionRepository.save(ApplicationCopilotSession.builder()
                .sessionId(sessionId).userId(userId).jobId(jobId).resumeId(resumeId).sessionType("APPLICATION")
                .status("STARTING")
                .platform(response.platform()).applicationUrl(response.applicationUrl())
                .statusMessage(response.message()).pagesVisited(response.pagesVisited())
                .autoSubmitAttempted(response.autoSubmitAttempted())
                .autoSubmitEnabled(autoSubmitEnabled).createdAt(createdAt).updatedAt(Instant.now())
                .expiresAt(createdAt.plus(LIVE_BROWSER_SESSION_MINUTES, ChronoUnit.MINUTES)).build());
    }

    @Transactional
    public void registerProfileResumeSync(UUID userId, UUID resumeId, AutomationSessionResponse response) {
        Instant createdAt = response.createdAt() > 0 ? Instant.ofEpochMilli(response.createdAt()) : Instant.now();
        sessionRepository.save(ApplicationCopilotSession.builder()
                .sessionId(response.id()).userId(userId).resumeId(resumeId).sessionType("PROFILE_RESUME_SYNC")
                .status(response.status()).platform(response.platform()).applicationUrl(response.applicationUrl())
                .statusMessage(response.message()).pagesVisited(response.pagesVisited())
                .autoSubmitAttempted(false).autoSubmitEnabled(false).createdAt(createdAt).updatedAt(Instant.now())
                .expiresAt(createdAt.plus(LIVE_BROWSER_SESSION_MINUTES, ChronoUnit.MINUTES)).build());
    }

    @Transactional(noRollbackFor = AuthException.class)
    public SessionOwner requireActive(UUID userId, String sessionId) {
        ApplicationCopilotSession session = sessionRepository.findBySessionIdAndUserId(sessionId, userId)
                .orElseThrow(() -> new AuthException("COPILOT_SESSION_NOT_FOUND", "Application session not found for this account"));
        if (session.isTerminal()) {
            throw new AuthException("COPILOT_SESSION_CLOSED", "This application session is already closed. Start a new session if you need to continue.");
        }
        Instant now = Instant.now();
        if ("SUBMISSION_UNVERIFIED".equals(session.getStatus())) throw new AuthException("SUBMISSION_REQUIRES_REVIEW","Verify the employer portal before another submission action.");
        if (session.isExpiredAt(now)) {
            markTerminal(session, "EXPIRED", now);
            sessionRepository.save(session);
            throw new AuthException("COPILOT_SESSION_EXPIRED", "This application session expired. Start a new session to continue.");
        }
        return new SessionOwner(session.getUserId(), session.getJobId(), session.getResumeId());
    }

    @Transactional
    public void updateStatus(UUID userId, String sessionId, AutomationSessionResponse response) {
        if (response == null || response.status() == null || response.status().isBlank()) return;
        ApplicationCopilotSession session = findOwned(userId, sessionId);
        if (session.isTerminal() || "SUBMISSION_UNVERIFIED".equals(session.getStatus())) return;
        Instant now = Instant.now();
        session.setStatus(response.status());
        session.setPlatform(response.platform());
        session.setApplicationUrl(response.applicationUrl());
        session.setStatusMessage(response.message());
        session.setPagesVisited(response.pagesVisited());
        session.setAutoSubmitAttempted(response.autoSubmitAttempted());
        session.setUpdatedAt(now);
        if (session.isTerminal()) session.setCompletedAt(now);
        sessionRepository.save(session);
    }

    /** Returns a lightweight persisted summary, expiring stale live-browser ownership deterministically. */
    @Transactional
    public AutomationSessionResponse getSnapshot(UUID userId, String sessionId) {
        ApplicationCopilotSession session = findOwned(userId, sessionId);
        Instant now = Instant.now();
        if (!session.isTerminal() && !"SUBMISSION_UNVERIFIED".equals(session.getStatus()) && session.isExpiredAt(now)) {
            markTerminal(session, "EXPIRED", now);
            sessionRepository.save(session);
        }
        return toResponse(session);
    }

    @Transactional(readOnly = true)
    public java.util.Optional<AutomationSessionResponse> unresolvedSubmission(UUID userId, UUID jobId) {
        return sessionRepository.findFirstByUserIdAndJobIdAndStatus(userId,jobId,"SUBMISSION_UNVERIFIED").map(this::toResponse);
    }

    @Transactional
    public void beginManualSubmission(UUID userId, String sessionId) {
        requireActive(userId,sessionId);
        var session=findOwned(userId,sessionId);
        if (!"APPLICATION".equals(session.getSessionType()) || !"AWAITING_REVIEW".equals(session.getStatus()))
            throw new AuthException("SUBMISSION_REQUIRES_REVIEW","Review the application before submitting.");
        if (unresolvedSubmission(userId,session.getJobId()).isPresent())
            throw new AuthException("SUBMISSION_REQUIRES_REVIEW","A previous submission must be verified.");
        var existing=applicationService.findForUserAndJob(userId,session.getJobId());
        if (existing.isPresent() && (existing.get().getStage()!=com.jobos.application.entity.Application.Stage.PREPARED
                || (!session.isAutoSubmitEnabled() && existing.get().getAutoSubmissionAttemptedAt()!=null)))
            throw new AuthException("SUBMISSION_REQUIRES_REVIEW","An application or previous submission attempt already exists.");
        session.setStatus("SUBMISSION_UNVERIFIED");
        session.setStatusMessage("Submission dispatched. Verify the employer's confirmation before trying again.");
        session.setUpdatedAt(Instant.now());
        try { sessionRepository.saveAndFlush(session); }
        catch (org.springframework.dao.DataIntegrityViolationException | org.springframework.dao.OptimisticLockingFailureException conflict) {
            throw new AuthException("SUBMISSION_REQUIRES_REVIEW","Another submission may already be in progress. Review the employer portal.");
        }
    }

    @Transactional
    public AutomationSessionResponse retainUnverified(UUID userId,String sessionId) {
        var session=findOwned(userId,sessionId);
        if ("SUBMISSION_UNVERIFIED".equals(session.getStatus())) {
            session.setStatusMessage("Submission could not be verified. Check the employer portal or confirmation email before proceeding.");
            sessionRepository.save(session);
        }
        return toResponse(session);
    }

    @Transactional
    public void resolveNotSubmitted(UUID userId,String sessionId) {
        var session=findOwned(userId,sessionId);
        if (!"SUBMISSION_UNVERIFIED".equals(session.getStatus()) || session.isAutoSubmitEnabled()
                || session.getUpdatedAt().isAfter(Instant.now().minusSeconds(180)))
            throw new AuthException("SUBMISSION_REQUIRES_REVIEW","Wait until the previous request has finished and verify its outcome. Automatic attempts need separate reconciliation.");
        markTerminal(session,"DISCARDED",Instant.now());
        session.setStatusMessage("User verified that the employer did not receive the application.");
        sessionRepository.save(session);
    }

    @Transactional
    public void recordSubmissionOnce(UUID userId, String sessionId, AutomationSessionResponse response) {
        ApplicationCopilotSession session = findOwned(userId, sessionId);
        if (!"APPLICATION".equals(session.getSessionType()) || session.getJobId() == null) {
            throw new AuthException("INVALID_COPILOT_SESSION_TYPE", "A profile resume sync is not a job application.");
        }
        if ("SUBMITTED".equals(session.getStatus())) return;
        if (session.isTerminal() && !(response == null && "EXPIRED".equals(session.getStatus()))) {
            throw new AuthException("COPILOT_SESSION_CLOSED", "This application session is no longer active");
        }
        if (response == null) session.setStatusMessage("User verified the employer's submission confirmation.");
        Instant now = Instant.now();
        if (response != null) {
            session.setPlatform(response.platform());
            session.setApplicationUrl(response.applicationUrl());
            session.setStatusMessage(response.message());
            session.setPagesVisited(response.pagesVisited());
            session.setAutoSubmitAttempted(response.autoSubmitAttempted());
        }
        markTerminal(session, "SUBMITTED", now);
        sessionRepository.saveAndFlush(session);
        var application = applicationService.recordExternalSubmission(session.getUserId(), session.getJobId(), session.getResumeId(), session.isAutoSubmitEnabled());
        var currentMatch = jobMatchRepository.findByUserIdAndJobId(session.getUserId(), session.getJobId());
        boolean activeBeastClaim = currentMatch.filter(match -> match.getStatus() == JobMatch.Status.PROCESSING && match.getBeastModeRunId() != null).isPresent();
        if (!activeBeastClaim && application != null) {
            sessionRepository.flush(); // Flush application FK before the JDBC queue insert.
            postApplicationWorkflow.enqueue(application.getId());
        }
        currentMatch.ifPresent(match -> {
            // The Beast worker owns completion until outreach finishes. Application receipt
            // is already durable above; preserve the active workflow claim.
            if (match.getStatus() == JobMatch.Status.PROCESSING && match.getBeastModeRunId() != null) return;
            match.setStatus(JobMatch.Status.APPLIED);
            match.setBeastModeProcessingStartedAt(null);
            jobMatchRepository.save(match);
        });
    }

    @Transactional
    public void markDiscarded(UUID userId, String sessionId) {
        ApplicationCopilotSession session = findOwned(userId, sessionId);
        if ("SUBMISSION_UNVERIFIED".equals(session.getStatus())) throw new AuthException("SUBMISSION_REQUIRES_REVIEW","Verify the uncertain submission before discarding.");
        if (!session.isTerminal()) {
            markTerminal(session, "DISCARDED", Instant.now());
            sessionRepository.save(session);
        }
    }

    @Transactional
    public void markExpired(UUID userId, String sessionId) {
        sessionRepository.findBySessionIdAndUserId(sessionId, userId).ifPresent(session -> {
            if (!session.isTerminal() && !"SUBMISSION_UNVERIFIED".equals(session.getStatus())) {
                markTerminal(session, "EXPIRED", Instant.now());
                sessionRepository.save(session);
            }
        });
    }

    private ApplicationCopilotSession findOwned(UUID userId, String sessionId) {
        return sessionRepository.findBySessionIdAndUserId(sessionId, userId)
                .orElseThrow(() -> new AuthException("COPILOT_SESSION_NOT_FOUND", "Application session not found for this account"));
    }

    private AutomationSessionResponse toResponse(ApplicationCopilotSession session) {
        return new AutomationSessionResponse(
                session.getSessionId(),
                session.getPlatform() == null ? "unknown" : session.getPlatform(),
                session.getApplicationUrl() == null ? "" : session.getApplicationUrl(),
                session.getStatus(),
                java.util.List.of(),
                "",
                session.getStatusMessage(),
                session.getCreatedAt() == null ? 0 : session.getCreatedAt().toEpochMilli(),
                session.getPagesVisited(),
                java.util.List.of(),
                session.getAutoSubmitAttempted());
    }

    private void markTerminal(ApplicationCopilotSession session, String status, Instant now) {
        session.setStatus(status);
        session.setUpdatedAt(now);
        session.setCompletedAt(now);
    }
}
