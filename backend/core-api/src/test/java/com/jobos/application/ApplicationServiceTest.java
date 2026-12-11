package com.jobos.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.application.entity.Application;
import com.jobos.application.repository.ApplicationEventRepository;
import com.jobos.application.repository.ApplicationRepository;
import com.jobos.application.service.ApplicationService;
import com.jobos.common.exception.AuthException;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ApplicationServiceTest {

    private ApplicationRepository applicationRepository;
    private ApplicationEventRepository eventRepository;
    private JobRepository jobRepository;
    private ResumeRepository resumeRepository;
    private ApplicationService applicationService;

    @BeforeEach
    void setUp() {
        applicationRepository = mock(ApplicationRepository.class);
        eventRepository = mock(ApplicationEventRepository.class);
        jobRepository = mock(JobRepository.class);
        resumeRepository = mock(ResumeRepository.class);
        when(jobRepository.findVisibleById(any(), any()))
                .thenAnswer(invocation -> Optional.of(Job.builder().id(invocation.getArgument(0)).build()));
        applicationService = new ApplicationService(
                applicationRepository, eventRepository, jobRepository, resumeRepository, new ObjectMapper(),
                mock(com.jobos.common.metrics.MetricsService.class),
                mock(com.jobos.beastmode.service.BeastModeRunProgressService.class));
    }


    @Test
    void onlyOneWorkerMayStartAnAutomaticSubmission() {
        UUID user = UUID.randomUUID(), job = UUID.randomUUID();
        Application prepared = Application.builder().id(UUID.randomUUID()).userId(user).jobId(job)
                .stage(Application.Stage.PREPARED).build();
        when(applicationRepository.findByUserIdAndJobId(user, job)).thenReturn(Optional.of(prepared));
        when(applicationRepository.claimAutomaticSubmission(eq(user), eq(job), any(Instant.class))).thenReturn(1, 0);
        applicationService.markAutomaticSubmissionAttempted(user, job);
        AuthException error = assertThrows(AuthException.class, () -> applicationService.markAutomaticSubmissionAttempted(user, job));
        assertEquals("AUTO_SUBMISSION_REQUIRES_REVIEW", error.getErrorCode());
        verify(eventRepository, times(1)).save(argThat(e -> e.getEventType().equals("AUTO_SUBMISSION_ATTEMPT_STARTED")));
    }

    @Test
    void createRejectsResumeOwnedByAnotherUser() {
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID resumeId = UUID.randomUUID();
        when(resumeRepository.findByIdAndUserId(resumeId, userId)).thenReturn(Optional.empty());

        assertThrows(AuthException.class, () -> applicationService.create(userId, jobId, resumeId));
        verify(applicationRepository, never()).save(any());
    }

    @Test
    void createRejectsTailoredResumeForDifferentJob() {
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        Resume resume = Resume.builder().id(UUID.randomUUID()).userId(userId)
                .type(Resume.Type.TAILORED).jobId(UUID.randomUUID()).rawText("resume")
                .createdAt(Instant.now()).build();
        when(resumeRepository.findByIdAndUserId(resume.getId(), userId)).thenReturn(Optional.of(resume));

        assertThrows(AuthException.class, () -> applicationService.create(userId, jobId, resume.getId()));
        verify(applicationRepository, never()).save(any());
    }

    @Test
    void createSavesApplicationAndLogsCreationEvent() {
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();

        when(applicationRepository.findByUserIdAndJobId(userId, jobId)).thenReturn(Optional.empty());
        when(applicationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Application result = applicationService.create(userId, jobId, null);

        assertEquals(Application.Stage.APPLIED, result.getStage());
        assertEquals(userId, result.getUserId());
        verify(eventRepository, times(1)).save(argThat(e -> e.getEventType().equals("APPLICATION_CREATED")));
    }

    @Test
    void createThrowsWhenApplicationAlreadyExistsForJob() {
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();

        Application existing = Application.builder().id(UUID.randomUUID()).userId(userId).jobId(jobId).build();
        when(applicationRepository.findByUserIdAndJobId(userId, jobId)).thenReturn(Optional.of(existing));

        assertThrows(AuthException.class, () -> applicationService.create(userId, jobId, null));
        verify(applicationRepository, never()).save(any());
    }

    @Test
    void createRejectsAJobThatIsNotVisibleToTheUser() {
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        when(jobRepository.findVisibleById(jobId, userId)).thenReturn(Optional.empty());

        assertThrows(AuthException.class, () -> applicationService.create(userId, jobId, null));
        verify(applicationRepository, never()).save(any());
    }

    @Test
    void updateStageChangesStageAndLogsTransitionEvent() {
        UUID userId = UUID.randomUUID();
        UUID applicationId = UUID.randomUUID();

        Application existing = Application.builder()
                .id(applicationId)
                .userId(userId)
                .jobId(UUID.randomUUID())
                .stage(Application.Stage.APPLIED)
                .appliedAt(Instant.now())
                .lastActivityAt(Instant.now().minusSeconds(3600))
                .build();

        when(applicationRepository.findById(applicationId)).thenReturn(Optional.of(existing));
        when(applicationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Application updated = applicationService.updateStage(
                userId, applicationId, Application.Stage.TECHNICAL, "Had a great call", null);

        assertEquals(Application.Stage.TECHNICAL, updated.getStage());
        assertEquals("Had a great call", updated.getNotes());
        verify(eventRepository).save(argThat(e ->
                e.getEventType().equals("STAGE_CHANGED")
                        && e.getPayload().get("from").asText().equals("APPLIED")
                        && e.getPayload().get("to").asText().equals("TECHNICAL")
        ));
    }

    @Test
    void updateStageRecordsSalaryOfferedWhenProvided() {
        UUID userId = UUID.randomUUID();
        UUID applicationId = UUID.randomUUID();

        Application existing = Application.builder()
                .id(applicationId)
                .userId(userId)
                .jobId(UUID.randomUUID())
                .stage(Application.Stage.MANAGER_ROUND)
                .appliedAt(Instant.now())
                .lastActivityAt(Instant.now().minusSeconds(3600))
                .build();

        when(applicationRepository.findById(applicationId)).thenReturn(Optional.of(existing));
        when(applicationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Application updated = applicationService.updateStage(
                userId, applicationId, Application.Stage.OFFER, null, new java.math.BigDecimal("145000"));

        assertEquals(new java.math.BigDecimal("145000"), updated.getSalaryOffered());
        verify(eventRepository).save(argThat(e ->
                e.getEventType().equals("STAGE_CHANGED")
                        && e.getPayload().has("salaryOffered")
                        && e.getPayload().get("salaryOffered").asText().equals("145000")
        ));
    }

    @Test
    void updateStageRejectsWhenApplicationBelongsToDifferentUser() {
        UUID ownerId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();
        UUID applicationId = UUID.randomUUID();

        Application existing = Application.builder().id(applicationId).userId(ownerId).build();
        when(applicationRepository.findById(applicationId)).thenReturn(Optional.of(existing));

        assertThrows(AuthException.class,
                () -> applicationService.updateStage(otherUserId, applicationId, Application.Stage.OFFER, null, null));
    }
    @Test
    void beastModePreparationReusesExistingAppliedApplicationWithoutCreatingAnotherPacket() {
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        Application existing = Application.builder().id(UUID.randomUUID()).userId(userId).jobId(jobId)
                .stage(Application.Stage.APPLIED).build();
        when(applicationRepository.findByUserIdAndJobId(userId, jobId)).thenReturn(Optional.of(existing));

        ApplicationService.BeastModePreparation result = applicationService.createPreparedForBeastMode(
                userId, jobId, null, runId);

        assertFalse(result.created());
        assertSame(existing, result.application());
        verify(applicationRepository, never()).save(any());
    }

    @Test
    void beastModePreparationCountsOnlyAReallyNewApplicationPacket() {
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID resumeId = null;
        when(applicationRepository.findByUserIdAndJobId(userId, jobId)).thenReturn(Optional.empty());
        when(applicationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ApplicationService.BeastModePreparation result = applicationService.createPreparedForBeastMode(
                userId, jobId, resumeId, runId);

        assertTrue(result.created());
        verify(eventRepository).save(argThat(event -> event.getEventType().equals("APPLICATION_PREPARED")));
    }

}
