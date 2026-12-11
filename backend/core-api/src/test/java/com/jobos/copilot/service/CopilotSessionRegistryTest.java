package com.jobos.copilot.service;

import com.jobos.application.service.ApplicationService;
import com.jobos.common.exception.AuthException;
import com.jobos.copilot.entity.ApplicationCopilotSession;
import com.jobos.copilot.dto.AutomationSessionResponse;
import com.jobos.copilot.repository.ApplicationCopilotSessionRepository;
import com.jobos.jobs.repository.JobMatchRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CopilotSessionRegistryTest {
    private ApplicationCopilotSessionRepository repository;
    private ApplicationService applicationService;
    private JobMatchRepository jobMatchRepository;
    private CopilotSessionRegistry registry;
    private com.jobos.application.service.PostApplicationWorkflow postApplicationWorkflow;

    @BeforeEach
    void setUp() {
        repository = mock(ApplicationCopilotSessionRepository.class);
        applicationService = mock(ApplicationService.class);
        jobMatchRepository = mock(JobMatchRepository.class);
        postApplicationWorkflow=mock(com.jobos.application.service.PostApplicationWorkflow.class);
        registry = new CopilotSessionRegistry(repository, applicationService, jobMatchRepository,postApplicationWorkflow);
        when(jobMatchRepository.findByUserIdAndJobId(any(), any())).thenReturn(Optional.empty());
    }

    @Test
    void profileResumeSyncCannotBeRecordedAsAnApplication() {
        UUID userId = UUID.randomUUID();
        var stored = session(userId, null, UUID.randomUUID(), "AWAITING_REVIEW", Instant.now().plusSeconds(300));
        stored.setSessionType("PROFILE_RESUME_SYNC");
        when(repository.findBySessionIdAndUserId("session-123", userId)).thenReturn(Optional.of(stored));
        var error = assertThrows(AuthException.class, () -> registry.recordSubmissionOnce(userId, "session-123", null));
        assertEquals("INVALID_COPILOT_SESSION_TYPE", error.getErrorCode());
        verifyNoInteractions(applicationService);
    }

    @Test
    void registerPersistsOwnerAndTenMinuteExpiryWithoutResumeContents() {
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID resumeId = UUID.randomUUID();
        Instant createdAt = Instant.now();

        registry.register(userId, jobId, resumeId, response("AWAITING_REVIEW", createdAt.toEpochMilli()), false);

        var captor = org.mockito.ArgumentCaptor.forClass(ApplicationCopilotSession.class);
        verify(repository).save(captor.capture());
        ApplicationCopilotSession stored = captor.getValue();
        assertEquals(userId, stored.getUserId());
        assertEquals(jobId, stored.getJobId());
        assertEquals(resumeId, stored.getResumeId());
        assertEquals("STARTING", stored.getStatus());
        assertFalse(stored.isAutoSubmitEnabled());
        assertEquals(Instant.ofEpochMilli(createdAt.toEpochMilli()).plusSeconds(600), stored.getExpiresAt());
    }

    @Test
    void ownerIsResolvedFromPersistedSession() {
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID resumeId = UUID.randomUUID();
        ApplicationCopilotSession stored = session(userId, jobId, resumeId, "AWAITING_REVIEW", Instant.now().plusSeconds(300));
        when(repository.findBySessionIdAndUserId("session-123", userId)).thenReturn(Optional.of(stored));

        CopilotSessionRegistry.SessionOwner owner = registry.requireActive(userId, "session-123");

        assertEquals(userId, owner.userId());
        assertEquals(jobId, owner.jobId());
        assertEquals(resumeId, owner.resumeId());
    }

    @Test
    void expiredSessionIsMarkedExpiredAndReturnsActionableError() {
        UUID userId = UUID.randomUUID();
        ApplicationCopilotSession stored = session(userId, UUID.randomUUID(), UUID.randomUUID(),
                "AWAITING_REVIEW", Instant.now().minusSeconds(1));
        when(repository.findBySessionIdAndUserId("session-123", userId)).thenReturn(Optional.of(stored));

        AuthException error = assertThrows(AuthException.class, () -> registry.requireActive(userId, "session-123"));

        assertEquals("EXPIRED", stored.getStatus());
        assertTrue(error.getMessage().toLowerCase().contains("expired"));
        verify(repository).save(stored);
    }

    @Test
    void completedSessionSummaryCanBeReadAfterBrowserContextCloses() {
        UUID userId = UUID.randomUUID();
        ApplicationCopilotSession stored = session(userId, UUID.randomUUID(), UUID.randomUUID(),
                "SUBMITTED", Instant.now().plusSeconds(300));
        stored.setPlatform("greenhouse");
        stored.setApplicationUrl("https://jobs.example/apply");
        stored.setStatusMessage("Application confirmation detected");
        stored.setPagesVisited(3);
        when(repository.findBySessionIdAndUserId("session-123", userId)).thenReturn(Optional.of(stored));

        AutomationSessionResponse summary = registry.getSnapshot(userId, "session-123");

        assertEquals("SUBMITTED", summary.status());
        assertEquals("greenhouse", summary.platform());
        assertEquals("https://jobs.example/apply", summary.applicationUrl());
        assertEquals("", summary.screenshotBase64());
        assertTrue(summary.detectedFields().isEmpty());
    }

    @Test
    void snapshotMarksAnAbandonedLiveSessionExpiredAfterTenMinutes() {
        UUID userId = UUID.randomUUID();
        ApplicationCopilotSession stored = session(userId, UUID.randomUUID(), UUID.randomUUID(),
                "AWAITING_REVIEW", Instant.now().minusSeconds(1));
        when(repository.findBySessionIdAndUserId("session-123", userId)).thenReturn(Optional.of(stored));

        AutomationSessionResponse summary = registry.getSnapshot(userId, "session-123");

        assertEquals("EXPIRED", summary.status());
        verify(repository).save(stored);
    }

    @Test
    void submissionIsRecordedOnlyOncePerSession() {
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID resumeId = UUID.randomUUID();
        ApplicationCopilotSession stored = session(userId, jobId, resumeId,
                "AWAITING_REVIEW", Instant.now().plusSeconds(300));
        when(repository.findBySessionIdAndUserId("session-123", userId)).thenReturn(Optional.of(stored));

        UUID applicationId=UUID.randomUUID();
        when(applicationService.recordExternalSubmission(userId,jobId,resumeId,false)).thenReturn(com.jobos.application.entity.Application.builder().id(applicationId).build());
        registry.recordSubmissionOnce(userId, "session-123", response("SUBMITTED", Instant.now().toEpochMilli()));
        registry.recordSubmissionOnce(userId, "session-123", response("SUBMITTED", Instant.now().toEpochMilli()));
        verify(postApplicationWorkflow,times(1)).enqueue(applicationId);

        assertEquals("SUBMITTED", stored.getStatus());
        verify(repository, times(1)).saveAndFlush(stored);
        verify(applicationService, times(1)).recordExternalSubmission(userId, jobId, resumeId, false);
    }

    @Test
    void confirmedSubmissionDoesNotFinishActiveBeastClaimBeforeOutreach() {
        UUID user = UUID.randomUUID(), job = UUID.randomUUID(), resume = UUID.randomUUID();
        var stored = session(user, job, resume, "AWAITING_REVIEW", Instant.now().plusSeconds(300));
        var match = com.jobos.jobs.entity.JobMatch.builder().userId(user).jobId(job)
                .beastModeRunId(UUID.randomUUID()).status(com.jobos.jobs.entity.JobMatch.Status.PROCESSING).build();
        when(repository.findBySessionIdAndUserId("session-123", user)).thenReturn(Optional.of(stored));
        when(jobMatchRepository.findByUserIdAndJobId(user, job)).thenReturn(Optional.of(match));
        registry.recordSubmissionOnce(user, "session-123", response("SUBMITTED", Instant.now().toEpochMilli()));
        assertEquals(com.jobos.jobs.entity.JobMatch.Status.PROCESSING, match.getStatus());
        verify(applicationService).recordExternalSubmission(user, job, resume, false);
        verify(jobMatchRepository, never()).save(any());
    }

    @Test
    void uncertainSubmissionSurvivesExpiryAndCanBeReconciledWithoutBrowser() {
        UUID user=UUID.randomUUID(),job=UUID.randomUUID(),resume=UUID.randomUUID();
        var stored=session(user,job,resume,"AWAITING_REVIEW",Instant.now().plusSeconds(300));
        when(repository.findBySessionIdAndUserId("session-123",user)).thenReturn(Optional.of(stored));
        when(applicationService.findForUserAndJob(user,job)).thenReturn(Optional.empty());
        registry.beginManualSubmission(user,"session-123");
        assertEquals("SUBMISSION_UNVERIFIED",stored.getStatus());
        stored.setExpiresAt(Instant.now().minusSeconds(1));
        assertEquals("SUBMISSION_UNVERIFIED",registry.getSnapshot(user,"session-123").status());
        assertThrows(AuthException.class,()->registry.beginManualSubmission(user,"session-123"));
        verify(applicationService,never()).recordExternalSubmission(any(),any(),any(),anyBoolean());
        registry.recordSubmissionOnce(user,"session-123",null);
        assertEquals("SUBMITTED",stored.getStatus());
        verify(applicationService).recordExternalSubmission(user,job,resume,false);
    }

    @Test
    void anotherUsersSessionCannotBeResolved() {
        UUID attacker = UUID.randomUUID();
        when(repository.findBySessionIdAndUserId("session-123", attacker)).thenReturn(Optional.empty());
        assertThrows(AuthException.class, () -> registry.requireActive(attacker, "session-123"));
    }

    private AutomationSessionResponse response(String status, long createdAt) {
        return new AutomationSessionResponse("session-123", "greenhouse", "https://jobs.example/apply",
                status, java.util.List.of(), "", "Review the application", createdAt, 1,
                java.util.List.of(), false);
    }

    private ApplicationCopilotSession session(UUID userId, UUID jobId, UUID resumeId,
                                               String status, Instant expiresAt) {
        Instant now = Instant.now();
        return ApplicationCopilotSession.builder()
                .sessionId("session-123").userId(userId).jobId(jobId).resumeId(resumeId)
                .status(status).autoSubmitEnabled(false).createdAt(now.minusSeconds(60))
                .updatedAt(now).expiresAt(expiresAt).build();
    }
}
