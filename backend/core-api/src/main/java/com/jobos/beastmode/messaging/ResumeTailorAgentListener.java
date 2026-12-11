package com.jobos.beastmode.messaging;

import com.jobos.application.service.ApplicationService;
import com.jobos.beastmode.entity.BeastModeRun;
import com.jobos.beastmode.repository.BeastModeRunRepository;
import com.jobos.common.messaging.RabbitMqConfig;
import com.jobos.jobs.entity.JobMatch;
import com.jobos.jobs.repository.JobMatchRepository;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.jobs.service.JobMatchingService;
import com.jobos.coverletter.service.CoverLetterService;
import com.jobos.referral.entity.Contact;
import com.jobos.referral.repository.ContactRepository;
import com.jobos.referral.service.ReferralEmailService;
import com.jobos.resume.dto.TailoredResumeResponse;
import com.jobos.resume.service.ResumeTailoringService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Consumes TailorAndApplyMessage from the resume-tailor queue. This is "one agent" in the
 * Module 13 sense: it's independently retryable (a thrown exception here triggers RabbitMQ's
 * DLX -> retry-queue -> redelivery cycle configured in RabbitMqConfig, not a hand-rolled
 * retry loop), and it's the same shape every other Module 13 agent (cover-letter,
 * interview-coach, etc.) would take — its own @RabbitListener, its own queue, same exchange.
 *
 * Prepares the application packet (tailored resume, cover letter and tracker record). Optional
 * verified referral emails and allow-listed employer submissions can run only when the user
 * explicitly enables those settings. Every external submission must be confirmed by the portal.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ResumeTailorAgentListener {

    private final ResumeTailoringService resumeTailoringService;
    private final ApplicationService applicationService;
    private final JobMatchRepository jobMatchRepository;
    private final BeastModeRunRepository beastModeRunRepository;
    private final ContactRepository contactRepository;
    private final ReferralEmailService referralEmailService;
    private final CoverLetterService coverLetterService;
    private final JobRepository jobRepository;
    private final com.jobos.common.metrics.MetricsService metricsService;
    private final com.jobos.notification.service.NotificationService notificationService;
    private final com.jobos.automationprefs.service.AutomationPreferencesService preferencesService;
    private final com.jobos.copilot.service.ApplicationCopilotService copilotService;
    private final com.jobos.referral.service.EmployeeEmailDiscoveryService employeeEmailDiscoveryService;
    private final com.jobos.beastmode.service.BeastModeRunProgressService runProgressService;

    private final JobMatchingService matchingService;

    @RabbitListener(queues = RabbitMqConfig.RESUME_TAILOR_QUEUE)
    public void handle(TailorAndApplyMessage message) {
        log.info("Beast Mode: tailoring resume for user {} / job {} (run {})",
                message.userId(), message.jobId(), message.beastModeRunId());

        BeastModeRun run = beastModeRunRepository.findById(message.beastModeRunId()).orElse(null);
        if (run == null || !message.userId().equals(run.getUserId()) || run.getStatus() != BeastModeRun.Status.RUNNING) {
            log.info("Beast Mode message {} refers to a missing or terminal run; skipping", message.taskId());
            return;
        }
        Instant claimedAt = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        int claimed = jobMatchRepository.claimBeastModeWork(
                message.userId(), message.jobId(), message.beastModeRunId(), claimedAt);
        if (claimed != 1) {
            log.info("Beast Mode message {} is already claimed, stale or processed; skipping duplicate delivery", message.taskId());
            runProgressService.completeIfFinished(run.getId());
            return;
        }

        boolean protectedExecution = false;
        try {
            checkpoint(message, claimedAt, "CLAIMED");
            int threshold = run.getConfigSnapshot() == null ? 75 : Math.max(50, Math.min(100, run.getConfigSnapshot().path("atsThreshold").asInt(75)));
            var assessment = matchingService.assessPreliminaryBeastModeMatch(
                    message.userId(), message.jobId(), run.getId(), claimedAt);
            if (assessment == JobMatchingService.Assessment.UNAVAILABLE) {
                runProgressService.appendError(run.getId(), message.jobId(),
                        "Contextual ATS scoring was unavailable. This job needs a full assessment before tailoring.");
                if (jobMatchRepository.releaseIneligibleClaim(message.userId(), message.jobId(), run.getId(), threshold) == 0
                        && ownsClaim(message, claimedAt)) {
                    markMatchStatus(message, claimedAt, JobMatch.Status.MANUAL_REVIEW);
                }
                return;
            }
            if (assessment == JobMatchingService.Assessment.COMPLETE) checkpoint(message, claimedAt, "CONTEXTUAL_ATS_SCORED");
            if (jobMatchRepository.releaseIneligibleClaim(message.userId(), message.jobId(), message.beastModeRunId(), threshold) == 1) {
                return;
            }
            var previouslyTracked = applicationService.findForUserAndJob(message.userId(), message.jobId());
            if (previouslyTracked.isPresent()) {
                var existingApplication = previouslyTracked.get();
                if (existingApplication.getStage() == com.jobos.application.entity.Application.Stage.APPLIED) {
                    if (jobMatchRepository.fenceSideEffects(message.userId(), message.jobId(), run.getId(), claimedAt) != 1) return;
                    protectedExecution = true;
                    checkpoint(message, claimedAt, "PROTECTED_EXECUTION");
                    coverLetterService.requestGenerationOnce(message.userId(), message.jobId(), existingApplication.getId());
                    if (!ownsClaim(message, claimedAt)) return;
                    reportReferralOutcome(message, run, existingApplication.getId());
                    markMatchStatus(message, claimedAt, JobMatch.Status.APPLIED);
                    return; // Do not retailor or submit a job already confirmed as applied.
                }
                if (existingApplication.getStage() != com.jobos.application.entity.Application.Stage.PREPARED) {
                    markMatchStatus(message, claimedAt, JobMatch.Status.MANUAL_REVIEW);
                    runProgressService.appendError(run.getId(), message.jobId(),
                            "An existing user-managed application stage was found; automatic submission was skipped.");
                    return; // Respect user-managed application stages; no background resubmission.
                }
                if (existingApplication.getAutoSubmissionAttemptedAt() != null) {
                    markMatchStatus(message, claimedAt, JobMatch.Status.MANUAL_REVIEW);
                    runProgressService.appendError(run.getId(), message.jobId(),
                            "A previous auto-submit attempt has an uncertain outcome. Verify the employer portal before retrying.");
                    return; // A previous worker may have reached the portal before crashing; verify manually.
                }
            }

            TailoredResumeResponse tailored =
                    resumeTailoringService.tailorResumeForJob(message.userId(), message.jobId());

            // Beast Mode's ATS >= 85 target (SAD §7 Step 5): if we didn't hit it, we still
            // keep the tailored resume (it's still an improvement, still versioned/rollback-able)
            // but we don't advance to auto-creating a tracked application for it — that's a
            // signal this one needs a human look, not a silent lower-quality auto-apply.
            if (tailored.atsAfter() < Math.max(85, threshold) || tailored.atsAfter() < tailored.atsBefore()) {
                log.info("Beast Mode: job {} tailored resume ATS {} below required target or baseline — flagging for manual review, not auto-tracking",
                        message.jobId(), tailored.atsAfter());
                metricsService.recordBeastModeAgentOutcome("below_ats_threshold");
                runProgressService.appendError(run.getId(), message.jobId(), "Tailored ATS score did not meet the threshold or baseline.");
                markMatchStatus(message, claimedAt, JobMatch.Status.MANUAL_REVIEW);
                return;
            }

            checkpoint(message, claimedAt, "ATS_VALIDATED");
            if (jobMatchRepository.fenceSideEffects(message.userId(), message.jobId(), run.getId(), claimedAt) != 1) return;
            protectedExecution = true;
            checkpoint(message, claimedAt, "PROTECTED_EXECUTION");
            var preparation = applicationService.createPreparedForBeastMode(
                    message.userId(), message.jobId(), tailored.id(), run.getId());
            var application = preparation.application();
            if (application.getStage() == com.jobos.application.entity.Application.Stage.APPLIED) {
                coverLetterService.requestGenerationOnce(message.userId(), message.jobId(), application.getId());
                if (!ownsClaim(message, claimedAt)) return;
                reportReferralOutcome(message, run, application.getId());
                markMatchStatus(message, claimedAt, JobMatch.Status.APPLIED);
                return; // A previous attempt already recorded a confirmed submission.
            }
            if (application.getStage() != com.jobos.application.entity.Application.Stage.PREPARED) {
                markMatchStatus(message, claimedAt, JobMatch.Status.MANUAL_REVIEW);
                return; // Preserve a user-managed application stage; never auto-submit it again.
            }
            checkpoint(message, claimedAt, "APPLICATION_PREPARED");
            var letter = coverLetterService.requestGenerationOnce(message.userId(), message.jobId(), application.getId());
            if (letter == null) throw new IllegalStateException("Cover letter was not created");
            coverLetterService.requireReady(message.userId(), message.jobId(), letter.getId());
            checkpoint(message, claimedAt, "DOCUMENTS_READY");
            metricsService.recordBeastModeAgentOutcome(preparation.created() ? "prepared" : "prepared_retry");

            // Auto-submit is opt-in per user and per employer domain. The automation worker
            // still stops for CAPTCHA, MFA, legal attestations, consent and unsupported fields.
            String applyUrl = jobRepository.findVisibleById(message.jobId(), message.userId()).map(j -> j.getApplyUrl()).orElse(null);
            if (!ownsClaim(message, claimedAt)) return;
            JobMatch.Status finalStatus;
            if (preferencesService.reserveAutoSubmission(message.userId(),
                    jobRepository.findVisibleById(message.jobId(), message.userId()).map(j -> j.getCompany()).orElse(null),
                    applyUrl)) {
                log.info("Beast Mode auto-submit is enabled for the allow-listed domain; invoking guarded Copilot flow");
                // Copilot validates the resume/application before persisting the uncertainty
                // marker and invoking the remote browser. A clear preflight exception is safe
                // to release from the daily attempt quota; an uncertain post-marker exception is not.
                com.jobos.copilot.dto.AutomationSessionResponse copilot;
                try {
                    if (!ownsClaim(message, claimedAt)) {
                        preferencesService.releaseAutoSubmissionReservation(message.userId());
                        return;
                    }
                    checkpoint(message, claimedAt, "BROWSER_DISPATCH");
                    copilot = copilotService.startSession(message.userId(), message.jobId(), tailored.id(), true);
                } catch (RuntimeException preflightFailure) {
                    boolean attemptRecorded = applicationService.findForUserAndJob(message.userId(), message.jobId())
                            .map(applicationRecord -> applicationRecord.getAutoSubmissionAttemptedAt() != null)
                            .orElse(false);
                    if (!attemptRecorded) preferencesService.releaseAutoSubmissionReservation(message.userId());
                    throw preflightFailure;
                }
                if ("SUBMITTED".equals(copilot.status())) {
                    finalStatus = JobMatch.Status.APPLIED;
                    notificationService.create(message.userId(), "BEAST_AUTO_SUBMITTED",
                            "Application submission confirmed", "The employer portal confirmed "
                                    + jobRepository.findVisibleById(message.jobId(), message.userId()).map(j -> j.getTitle() + " at " + j.getCompany()).orElse("the application"),
                            "/applications");
                } else {
                    if (Boolean.FALSE.equals(copilot.autoSubmitAttempted())) {
                        preferencesService.releaseAutoSubmissionReservation(message.userId());
                    }
                    // A submit attempt without a portal confirmation is ambiguous. Stop automatic
                    // retries and require a human to verify the employer portal before retrying.
                    finalStatus = JobMatch.Status.MANUAL_REVIEW;
                    runProgressService.appendError(run.getId(), message.jobId(),
                            "Employer portal did not confirm submission (" + copilot.status() + "): "
                                    + (copilot.message() == null ? "Manual verification required." : copilot.message()));
                }
            } else {
                finalStatus = JobMatch.Status.PREPARED;
            }

            checkpoint(message, claimedAt, "APPLICATION_OUTCOME_" + finalStatus.name());
            // Keep the claim active until outreach outcomes are recorded.
            if (!ownsClaim(message, claimedAt)) return;
            reportReferralOutcome(message, run, application.getId());
            checkpoint(message, claimedAt, "OUTREACH_EVALUATED");
            markMatchStatus(message, claimedAt, finalStatus);

        } catch (Exception e) {
            log.error("Beast Mode: failed to process job {} for user {}: {}",
                    message.jobId(), message.userId(), e.getMessage(), e);
            metricsService.recordBeastModeAgentOutcome("failed");
            if (protectedExecution) {
                // Never replay a protected stage on a transport or persistence exception.
                // A confirmed application is retained; everything else requires reconciliation.
                boolean applied = applicationService.findForUserAndJob(message.userId(), message.jobId())
                        .map(a -> a.getStage() == com.jobos.application.entity.Application.Stage.APPLIED).orElse(false);
                JobMatch.Status outcome = applied ? JobMatch.Status.APPLIED : JobMatch.Status.MANUAL_REVIEW;
                jobMatchRepository.finishProcessingClaim(message.userId(), message.jobId(), message.beastModeRunId(), claimedAt, outcome.name());
                runProgressService.appendError(run.getId(), message.jobId(), "Protected workflow interrupted; reconcile before retrying.");
                return;
            }
            jobMatchRepository.finishProcessingClaim(message.userId(), message.jobId(), message.beastModeRunId(), claimedAt, JobMatch.Status.NEW.name());
            throw e; // transient errors stay out of the run report unless retry attempts are exhausted
        } finally {
            if (run != null) runProgressService.completeIfFinished(run.getId());
        }
    }

    /**
     * Terminal RabbitMQ failure. Clear only the claim for the failed job so a later Run Now
     * can retry it without reprocessing jobs that already succeeded or creating duplicate applications.
     */
    @RabbitListener(queues = RabbitMqConfig.RESUME_TAILOR_DLQ)
    @Transactional
    public void handleTerminalFailure(TailorAndApplyMessage message) {
        BeastModeRun run = beastModeRunRepository.findById(message.beastModeRunId()).orElse(null);
        if (run != null && message.userId().equals(run.getUserId())
                && jobMatchRepository.releaseQueuedClaim(message.userId(), message.jobId(), message.beastModeRunId()) == 1) {
            runProgressService.appendError(run.getId(), message.jobId(),
                    "Worker retries exhausted; Beast Mode work remains available for retry");
            runProgressService.completeIfFinished(run.getId());
        }
    }

    private void reportReferralOutcome(TailorAndApplyMessage message, BeastModeRun run, UUID applicationId) {
        try {
            draftReferralIfContactAvailable(message, run, applicationId);
        } catch (RuntimeException failure) {
            log.warn("Referral workflow failed for job {}", message.jobId(), failure);
            runProgressService.appendError(run.getId(), message.jobId(), "Referral workflow failed; check contact and delivery status.");
        }
    }

    private void draftReferralIfContactAvailable(TailorAndApplyMessage message, BeastModeRun run, UUID applicationId) {
        var job = jobRepository.findVisibleById(message.jobId(), message.userId()).orElse(null);
        if (job == null) return;

        List<Contact> matches = contactRepository.findByUserIdAndCompanyFuzzy(message.userId(), job.getCompany());
        var preferences = preferencesService.getEntity(message.userId());
        boolean hasVerifiedReferralTarget = matches.stream().anyMatch(c -> c.isEmailVerified()
                && c.getEmail() != null && !c.getEmail().isBlank()
                && c.getConfidenceScore() != null && c.getConfidenceScore().doubleValue() >= 0.90);
        if ((preferences.isAutoDiscoverContacts() || preferences.isAutoSendReferrals()) && !hasVerifiedReferralTarget) {
            String domain = preferencesService.resolveCompanyDomain(message.userId(), job.getCompany(), job.getApplyUrl());
            if (domain != null) {
                try {
                    employeeEmailDiscoveryService.discover(message.userId(), job.getCompany(), domain);
                    matches = contactRepository.findByUserIdAndCompanyFuzzy(message.userId(), job.getCompany());
                } catch (Exception discoveryFailure) {
                    log.info("No employee contacts discovered for {}: {}", job.getCompany(), discoveryFailure.getMessage());
                    runProgressService.appendError(run.getId(), message.jobId(), "Recruiter discovery failed; check provider configuration.");
                }
            }
        }
        Optional<Contact> bestContact = matches.stream()
                .filter(c -> c.getEmail() != null && !c.getEmail().isBlank())
                .filter(c -> !preferences.isAutoSendReferrals() || (c.isEmailVerified() && c.getConfidenceScore() != null && c.getConfidenceScore().doubleValue() >= 0.90))
                .sorted((a, b) -> java.util.Comparator.nullsLast(java.util.Comparator.<java.math.BigDecimal>reverseOrder())
                        .compare(a.getConfidenceScore(), b.getConfidenceScore()))
                .findFirst();

        if (bestContact.isPresent()) {
            try {
                var generated = referralEmailService.generateDraftForBeastMode(
                        message.userId(), bestContact.get().getId(), message.jobId(), applicationId, run.getId());
                var draft = generated.email();
                if (preferences.isAutoSendReferrals()) {
                    var sent = referralEmailService.send(message.userId(), draft.getId(), draft.getSubject(), draft.getBody());
                    if (!java.util.EnumSet.of(com.jobos.referral.entity.ReferralEmail.Status.SENT, com.jobos.referral.entity.ReferralEmail.Status.DELIVERED, com.jobos.referral.entity.ReferralEmail.Status.OPENED, com.jobos.referral.entity.ReferralEmail.Status.REPLIED).contains(sent.getStatus())) {
                        runProgressService.appendError(run.getId(), message.jobId(), "Referral send outcome: " + sent.getStatus() + "; verify before retrying.");
                    }
                }
            } catch (Exception e) {
                log.warn("Beast Mode: referral draft generation failed for job {}: {}", message.jobId(), e.getMessage());
                runProgressService.appendError(run.getId(), message.jobId(), "Referral generation or delivery failed; review before retrying.");
            }
        } else if (preferences.isAutoDiscoverContacts() || preferences.isAutoSendReferrals()) {
            runProgressService.appendError(run.getId(), message.jobId(), "No eligible recruiter contact found.");
        }
    }

    private void checkpoint(TailorAndApplyMessage message, Instant claimedAt, String stage) {
        jobMatchRepository.recordWorkflowStage(message.userId(), message.jobId(), message.beastModeRunId(), claimedAt, stage);
    }

    /** Keep match status truthful: tailoring is preparation, never proof of submission. */
    private boolean ownsClaim(TailorAndApplyMessage message, Instant claimedAt) {
        return jobMatchRepository.ownsProcessingClaim(message.userId(), message.jobId(), message.beastModeRunId(), claimedAt);
    }

    private void markMatchStatus(TailorAndApplyMessage message, Instant claimedAt, JobMatch.Status status) {
        if (jobMatchRepository.finishProcessingClaim(message.userId(), message.jobId(), message.beastModeRunId(), claimedAt, status.name()) != 1) {
            // Copilot records confirmed submissions before returning to the orchestrator.
            if (status == JobMatch.Status.APPLIED && jobMatchRepository.findByUserIdAndJobId(message.userId(), message.jobId())
                    .filter(m -> message.beastModeRunId().equals(m.getBeastModeRunId()) && m.getStatus() == JobMatch.Status.APPLIED).isPresent()) return;
            throw new IllegalStateException("Worker no longer owns processing claim; reconcile external outcome");
        }
    }

}
