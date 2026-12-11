package com.jobos.beastmode;

import com.jobos.application.entity.Application;
import com.jobos.application.service.ApplicationService;
import com.jobos.automationprefs.entity.UserAutomationPreferences;
import com.jobos.automationprefs.service.AutomationPreferencesService;
import com.jobos.beastmode.entity.BeastModeRun;
import com.jobos.beastmode.messaging.ResumeTailorAgentListener;
import com.jobos.beastmode.messaging.TailorAndApplyMessage;
import com.jobos.beastmode.repository.BeastModeRunRepository;
import com.jobos.common.metrics.MetricsService;
import com.jobos.copilot.dto.AutomationSessionResponse;
import com.jobos.copilot.service.ApplicationCopilotService;
import com.jobos.coverletter.service.CoverLetterService;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.entity.JobMatch;
import com.jobos.jobs.repository.JobMatchRepository;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.jobs.service.JobMatchingService;
import com.jobos.notification.service.NotificationService;
import com.jobos.referral.entity.Contact;
import com.jobos.referral.entity.ReferralEmail;
import com.jobos.referral.repository.ContactRepository;
import com.jobos.referral.service.EmployeeEmailDiscoveryService;
import com.jobos.referral.service.ReferralEmailService;
import com.jobos.resume.service.ResumeTailoringService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.inOrder;

class ResumeTailorAgentListenerTest {


    @Test
    void contextualScoreUnavailablePreventsTailoringAndExternalActions() {
        UUID user = UUID.randomUUID();
        UUID job = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        var matches = mock(JobMatchRepository.class);
        var runs = mock(BeastModeRunRepository.class);
        var matching = mock(JobMatchingService.class);
        var tailoring = mock(ResumeTailoringService.class);
        var applications = mock(ApplicationService.class);
        var copilot = mock(ApplicationCopilotService.class);
        var referrals = mock(ReferralEmailService.class);
        var progress = mock(com.jobos.beastmode.service.BeastModeRunProgressService.class);
        when(runs.findById(runId)).thenReturn(Optional.of(BeastModeRun.builder().id(runId)
                .userId(user).status(BeastModeRun.Status.RUNNING).build()));
        when(matches.claimBeastModeWork(eq(user), eq(job), eq(runId), any())).thenReturn(1);
        when(matching.assessPreliminaryBeastModeMatch(eq(user), eq(job), eq(runId), any()))
                .thenReturn(JobMatchingService.Assessment.UNAVAILABLE);
        when(matches.releaseIneligibleClaim(user, job, runId, 75)).thenReturn(1);
        var listener = new ResumeTailorAgentListener(tailoring, applications, matches, runs,
                mock(ContactRepository.class), referrals, mock(CoverLetterService.class), mock(JobRepository.class),
                mock(MetricsService.class), mock(NotificationService.class), mock(AutomationPreferencesService.class),
                copilot, mock(EmployeeEmailDiscoveryService.class), progress, matching);

        listener.handle(new TailorAndApplyMessage(UUID.randomUUID(), user, job, runId));

        verify(matches).releaseIneligibleClaim(user, job, runId, 75);
        verify(progress).appendError(eq(runId), eq(job), org.mockito.ArgumentMatchers.contains("Contextual ATS scoring"));
        org.mockito.Mockito.verifyNoInteractions(tailoring, applications, copilot, referrals);
    }

    @Test
    void fullAutomationSubmitsEligibleApplicationWithoutManualCopilotAction() {
        JobMatchRepository matches = mock(JobMatchRepository.class);
        BeastModeRunRepository runs = mock(BeastModeRunRepository.class);
        NotificationService notifications = mock(NotificationService.class);
        ApplicationService applications = mock(ApplicationService.class);
        ResumeTailoringService tailoring = mock(ResumeTailoringService.class);
        JobRepository jobs = mock(JobRepository.class);
        AutomationPreferencesService preferences = mock(AutomationPreferencesService.class);
        ApplicationCopilotService copilot = mock(ApplicationCopilotService.class);
        ContactRepository contacts = mock(ContactRepository.class);

        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID resumeId = UUID.randomUUID();
        UUID applicationId = UUID.randomUUID();
        JobMatch match = JobMatch.builder().userId(userId).jobId(jobId)
                .status(JobMatch.Status.NEW).beastModeRunId(runId).build();
        BeastModeRun run = BeastModeRun.builder().id(runId).userId(userId)
                .status(BeastModeRun.Status.RUNNING).build();
        Job job = Job.builder().id(jobId).title("Backend Engineer").company("Acme")
                .applyUrl("https://careers.acme.com/jobs/123").description("Java role")
                .source("TEST").sourceJobId("123").scrapedAt(Instant.now())
                .createdAt(Instant.now()).updatedAt(Instant.now()).build();
        Application prepared = Application.builder().id(applicationId).userId(userId).jobId(jobId)
                .stage(Application.Stage.PREPARED).build();

        when(runs.findById(runId)).thenReturn(Optional.of(run));
        when(matches.findByUserIdAndJobId(userId, jobId)).thenReturn(Optional.of(match));
        when(matches.claimBeastModeWork(eq(userId), eq(jobId), eq(runId), any(Instant.class))).thenReturn(1);
        when(matches.ownsProcessingClaim(eq(userId), eq(jobId), eq(runId), any())).thenReturn(true);
        when(matches.fenceSideEffects(eq(userId), eq(jobId), eq(runId), any())).thenReturn(1);
        when(matches.finishProcessingClaim(eq(userId), eq(jobId), eq(runId), any(), any())).thenReturn(1);
        when(matches.countByBeastModeRunIdAndStatusIn(eq(runId), any())).thenReturn(0L);
        when(tailoring.tailorResumeForJob(userId, jobId)).thenReturn(
                new com.jobos.resume.dto.TailoredResumeResponse(resumeId, 1, null, 75, 91,
                        List.of("Spring Boot"), List.of(), "/resume.pdf", null, "latex"));
        when(applications.findForUserAndJob(userId, jobId)).thenReturn(Optional.empty());
        when(applications.createPreparedForBeastMode(userId, jobId, resumeId, runId))
                .thenReturn(new ApplicationService.BeastModePreparation(prepared, true));
        when(jobs.findVisibleById(jobId, userId)).thenReturn(Optional.of(job));
        UUID contactId = UUID.randomUUID();
        Contact verifiedContact = Contact.builder().id(contactId).userId(userId).company("Acme")
                .name("Recruiter").email("recruiter@acme.com").emailVerified(true)
                .confidenceScore(new java.math.BigDecimal("0.97")).active(true).build();
        ReferralEmail referralDraft = ReferralEmail.builder().id(UUID.randomUUID()).contactId(contactId)
                .applicationId(applicationId).subject("Referral request").body("Hello")
                .status(ReferralEmail.Status.DRAFT).createdAt(Instant.now()).build();
        when(contacts.findByUserIdAndCompanyFuzzy(userId, "Acme")).thenReturn(List.of(verifiedContact));
        when(preferences.getEntity(userId)).thenReturn(UserAutomationPreferences.builder()
                .userId(userId).autoSendReferrals(true).build());
        when(preferences.reserveAutoSubmission(userId, "Acme", job.getApplyUrl())).thenReturn(true);
        when(copilot.startSession(userId, jobId, resumeId, true)).thenReturn(
                new AutomationSessionResponse("session-1", "greenhouse", job.getApplyUrl(), "SUBMITTED",
                        List.of(), "", "Employer confirmation received", 1L, 2, List.of(), true));
        ReferralEmailService referralService = mock(ReferralEmailService.class);
        when(referralService.generateDraftForBeastMode(userId, contactId, jobId, applicationId, runId))
                .thenReturn(new ReferralEmailService.BeastModeReferral(referralDraft, true));
        when(referralService.send(userId, referralDraft.getId(), referralDraft.getSubject(), referralDraft.getBody()))
                .thenReturn(referralDraft);

        var metrics = mock(MetricsService.class);
        var letters = mock(CoverLetterService.class);
        when(letters.requestGenerationOnce(userId, jobId, applicationId)).thenReturn(com.jobos.coverletter.entity.CoverLetter.builder().id(UUID.randomUUID()).build());
        ResumeTailorAgentListener listener = new ResumeTailorAgentListener(
                tailoring, applications, matches, runs, contacts,
                referralService, letters, jobs,
                metrics, notifications, preferences, copilot, mock(EmployeeEmailDiscoveryService.class),
                mock(com.jobos.beastmode.service.BeastModeRunProgressService.class), mock(JobMatchingService.class));

        listener.handle(new TailorAndApplyMessage(UUID.randomUUID(), userId, jobId, runId));

        var order = inOrder(letters, copilot);
        order.verify(letters).requireReady(eq(userId), eq(jobId), any());
        order.verify(copilot).startSession(userId, jobId, resumeId, true);
        verify(referralService).generateDraftForBeastMode(userId, contactId, jobId, applicationId, runId);
        verify(referralService).send(userId, referralDraft.getId(), referralDraft.getSubject(), referralDraft.getBody());
        verify(matches).finishProcessingClaim(eq(userId), eq(jobId), eq(runId), any(), eq("APPLIED"));
        verify(applications).createPreparedForBeastMode(userId, jobId, resumeId, runId);
        verify(notifications).create(eq(userId), eq("BEAST_AUTO_SUBMITTED"), any(), any(), eq("/applications"));
    }

    @Test
    void tailoringFailureCannotReleaseAnotherWorkersQuotaReservation() {
        UUID user = UUID.randomUUID();
        UUID job = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        var matches = mock(JobMatchRepository.class);
        var runs = mock(BeastModeRunRepository.class);
        var preferences = mock(AutomationPreferencesService.class);
        var tailoring = mock(ResumeTailoringService.class);
        when(runs.findById(runId)).thenReturn(Optional.of(BeastModeRun.builder().id(runId)
                .userId(user).status(BeastModeRun.Status.RUNNING).build()));
        when(matches.claimBeastModeWork(eq(user), eq(job), eq(runId), any())).thenReturn(1);
        when(matches.ownsProcessingClaim(eq(user), eq(job), eq(runId), any())).thenReturn(true);
        when(matches.fenceSideEffects(eq(user), eq(job), eq(runId), any())).thenReturn(1);
        when(matches.finishProcessingClaim(eq(user), eq(job), eq(runId), any(), any())).thenReturn(1);
        when(tailoring.tailorResumeForJob(user, job)).thenThrow(new IllegalStateException("fixture failure"));
        var listener = new ResumeTailorAgentListener(tailoring, mock(ApplicationService.class), matches, runs,
                mock(ContactRepository.class), mock(ReferralEmailService.class), mock(CoverLetterService.class),
                mock(JobRepository.class), mock(MetricsService.class), mock(NotificationService.class),
                preferences, mock(ApplicationCopilotService.class), mock(EmployeeEmailDiscoveryService.class),
                mock(com.jobos.beastmode.service.BeastModeRunProgressService.class), mock(JobMatchingService.class));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> listener.handle(new TailorAndApplyMessage(UUID.randomUUID(), user, job, runId)));
        verify(matches).finishProcessingClaim(eq(user), eq(job), eq(runId), any(), eq("NEW"));
        verify(preferences, never()).releaseAutoSubmissionReservation(user);
    }

    @Test
    void failureAfterFenceRequiresReconciliationInsteadOfAutomaticReplay() {
        UUID user = UUID.randomUUID(), job = UUID.randomUUID(), runId = UUID.randomUUID(), resume = UUID.randomUUID();
        var matches = mock(JobMatchRepository.class);
        var runs = mock(BeastModeRunRepository.class);
        var tailoring = mock(ResumeTailoringService.class);
        var applications = mock(ApplicationService.class);
        var progress = mock(com.jobos.beastmode.service.BeastModeRunProgressService.class);
        when(runs.findById(runId)).thenReturn(Optional.of(BeastModeRun.builder().id(runId).userId(user).status(BeastModeRun.Status.RUNNING).build()));
        when(matches.claimBeastModeWork(eq(user), eq(job), eq(runId), any())).thenReturn(1);
        when(matches.fenceSideEffects(eq(user), eq(job), eq(runId), any())).thenReturn(1);
        when(tailoring.tailorResumeForJob(user, job)).thenReturn(new com.jobos.resume.dto.TailoredResumeResponse(resume, 1, null, 75, 91, List.of(), List.of(), "/resume.pdf", null, "latex"));
        when(applications.findForUserAndJob(user, job)).thenReturn(Optional.empty());
        when(applications.createPreparedForBeastMode(user, job, resume, runId)).thenThrow(new IllegalStateException("protected fixture failure"));
        var listener = new ResumeTailorAgentListener(tailoring, applications, matches, runs, mock(ContactRepository.class), mock(ReferralEmailService.class), mock(CoverLetterService.class), mock(JobRepository.class), mock(MetricsService.class), mock(NotificationService.class), mock(AutomationPreferencesService.class), mock(ApplicationCopilotService.class), mock(EmployeeEmailDiscoveryService.class), progress, mock(JobMatchingService.class));
        listener.handle(new TailorAndApplyMessage(UUID.randomUUID(), user, job, runId));
        verify(matches).finishProcessingClaim(eq(user), eq(job), eq(runId), any(), eq("MANUAL_REVIEW"));
        verify(matches, never()).finishProcessingClaim(eq(user), eq(job), eq(runId), any(), eq("NEW"));
        verify(progress).appendError(eq(runId), eq(job), any());
    }

    @Test
    void terminalFailureClearsOnlyTheFailedJobClaimAndLetsRemainingWorkFinish() {
        JobMatchRepository jobMatchRepository = mock(JobMatchRepository.class);
        BeastModeRunRepository runRepository = mock(BeastModeRunRepository.class);
        NotificationService notificationService = mock(NotificationService.class);
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();

        JobMatch match = JobMatch.builder()
                .userId(userId)
                .jobId(jobId)
                .status(JobMatch.Status.NEW)
                .beastModeRunId(runId)
                .build();
        BeastModeRun run = BeastModeRun.builder()
                .id(runId)
                .userId(userId)
                .status(BeastModeRun.Status.RUNNING)
                .build();

        when(jobMatchRepository.releaseQueuedClaim(userId, jobId, runId)).thenReturn(1);
        when(runRepository.findById(runId)).thenReturn(Optional.of(run));
        when(runRepository.save(any(BeastModeRun.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var progress = mock(com.jobos.beastmode.service.BeastModeRunProgressService.class);
        ResumeTailorAgentListener listener = new ResumeTailorAgentListener(
                mock(ResumeTailoringService.class),
                mock(ApplicationService.class),
                jobMatchRepository,
                runRepository,
                mock(ContactRepository.class),
                mock(ReferralEmailService.class),
                mock(CoverLetterService.class),
                mock(JobRepository.class),
                mock(MetricsService.class),
                notificationService,
                mock(AutomationPreferencesService.class),
                mock(ApplicationCopilotService.class),
                mock(EmployeeEmailDiscoveryService.class), progress, mock(JobMatchingService.class));

        listener.handleTerminalFailure(new TailorAndApplyMessage(UUID.randomUUID(), userId, jobId, runId));

        assertEquals(BeastModeRun.Status.RUNNING, run.getStatus()); // failure state is updated by the locked progress service
        verify(jobMatchRepository).releaseQueuedClaim(userId, jobId, runId);
        verify(progress).appendError(eq(runId), eq(jobId), any());
        verify(progress).completeIfFinished(runId);
    }
    @Test
    void alreadyAppliedJobIsNotRetailoredOrSubmittedAgain() {
        JobMatchRepository matches = mock(JobMatchRepository.class);
        BeastModeRunRepository runs = mock(BeastModeRunRepository.class);
        ApplicationService applications = mock(ApplicationService.class);
        NotificationService notifications = mock(NotificationService.class);
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID applicationId = UUID.randomUUID();
        JobMatch match = JobMatch.builder().userId(userId).jobId(jobId)
                .status(JobMatch.Status.NEW).beastModeRunId(runId).build();
        BeastModeRun run = BeastModeRun.builder().id(runId).userId(userId)
                .status(BeastModeRun.Status.RUNNING).build();
        Application alreadyApplied = Application.builder().id(applicationId).userId(userId).jobId(jobId)
                .stage(Application.Stage.APPLIED).build();
        when(runs.findById(runId)).thenReturn(Optional.of(run));
        when(matches.claimBeastModeWork(eq(userId), eq(jobId), eq(runId), any(Instant.class))).thenReturn(1);
        when(matches.ownsProcessingClaim(eq(userId), eq(jobId), eq(runId), any())).thenReturn(true);
        when(matches.fenceSideEffects(eq(userId), eq(jobId), eq(runId), any())).thenReturn(1);
        when(matches.finishProcessingClaim(eq(userId), eq(jobId), eq(runId), any(), any())).thenReturn(1);
        when(applications.findForUserAndJob(userId, jobId)).thenReturn(Optional.of(alreadyApplied));

        ResumeTailorAgentListener listener = new ResumeTailorAgentListener(
                mock(ResumeTailoringService.class), applications, matches, runs, mock(ContactRepository.class),
                mock(ReferralEmailService.class), mock(CoverLetterService.class), mock(JobRepository.class),
                mock(MetricsService.class), notifications, mock(AutomationPreferencesService.class),
                mock(ApplicationCopilotService.class), mock(EmployeeEmailDiscoveryService.class),
                mock(com.jobos.beastmode.service.BeastModeRunProgressService.class), mock(JobMatchingService.class));

        listener.handle(new TailorAndApplyMessage(UUID.randomUUID(), userId, jobId, runId));

        verify(applications, never()).createPreparedForBeastMode(any(), any(), any(), any());
    }

    @Test
    void uncertainPreviousAutoSubmitIsSentToManualReviewInsteadOfSubmittingAgain() {
        JobMatchRepository matches = mock(JobMatchRepository.class);
        BeastModeRunRepository runs = mock(BeastModeRunRepository.class);
        ApplicationService applications = mock(ApplicationService.class);
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        Application uncertain = Application.builder().id(UUID.randomUUID()).userId(userId).jobId(jobId)
                .stage(Application.Stage.PREPARED).autoSubmissionAttemptedAt(Instant.now()).build();
        JobMatch match = JobMatch.builder().userId(userId).jobId(jobId)
                .status(JobMatch.Status.NEW).beastModeRunId(runId).build();
        BeastModeRun run = BeastModeRun.builder().id(runId).userId(userId)
                .status(BeastModeRun.Status.RUNNING).build();
        when(runs.findById(runId)).thenReturn(Optional.of(run));
        when(matches.claimBeastModeWork(eq(userId), eq(jobId), eq(runId), any(Instant.class))).thenReturn(1);
        when(matches.ownsProcessingClaim(eq(userId), eq(jobId), eq(runId), any())).thenReturn(true);
        when(matches.fenceSideEffects(eq(userId), eq(jobId), eq(runId), any())).thenReturn(1);
        when(matches.finishProcessingClaim(eq(userId), eq(jobId), eq(runId), any(), any())).thenReturn(1);
        when(matches.findByUserIdAndJobId(userId, jobId)).thenReturn(Optional.of(match));
        when(applications.findForUserAndJob(userId, jobId)).thenReturn(Optional.of(uncertain));

        ResumeTailorAgentListener listener = new ResumeTailorAgentListener(
                mock(ResumeTailoringService.class), applications, matches, runs, mock(ContactRepository.class),
                mock(ReferralEmailService.class), mock(CoverLetterService.class), mock(JobRepository.class),
                mock(MetricsService.class), mock(NotificationService.class), mock(AutomationPreferencesService.class),
                mock(ApplicationCopilotService.class), mock(EmployeeEmailDiscoveryService.class),
                mock(com.jobos.beastmode.service.BeastModeRunProgressService.class), mock(JobMatchingService.class));

        listener.handle(new TailorAndApplyMessage(UUID.randomUUID(), userId, jobId, runId));

        verify(applications, never()).markAutomaticSubmissionAttempted(any(), any());
        verify(applications, never()).createPreparedForBeastMode(any(), any(), any(), any());
        verify(matches).finishProcessingClaim(eq(userId), eq(jobId), eq(runId), any(), eq("MANUAL_REVIEW"));
    }

}
