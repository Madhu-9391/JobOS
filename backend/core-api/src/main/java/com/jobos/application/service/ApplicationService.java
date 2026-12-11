package com.jobos.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.application.entity.Application;
import com.jobos.application.entity.ApplicationEvent;
import com.jobos.application.repository.ApplicationEventRepository;
import com.jobos.application.repository.ApplicationRepository;
import com.jobos.common.exception.AuthException;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.jobs.service.LinkedInJobLink;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ApplicationService {

    private final ApplicationRepository applicationRepository;
    private final ApplicationEventRepository eventRepository;
    private final JobRepository jobRepository;
    private final ResumeRepository resumeRepository;
    private final ObjectMapper objectMapper;
    private final com.jobos.common.metrics.MetricsService metricsService;
    private final com.jobos.beastmode.service.BeastModeRunProgressService beastModeRunProgressService;

    public record BeastModePreparation(Application application, boolean created) { }

    @Transactional
    public Application create(UUID userId, UUID jobId, UUID resumeId) {
        Job job = requireVisibleJob(userId, jobId);
        validateResumeReference(userId, jobId, resumeId);
        applicationRepository.findByUserIdAndJobId(userId, jobId).ifPresent(existing -> {
            throw new AuthException("APPLICATION_ALREADY_EXISTS", "You've already tracked an application for this job");
        });

        boolean requiresLinkedInHandoff = LinkedInJobLink.requiresManualHandoff(job.getApplyUrl());
        Instant now = Instant.now();
        Application application = Application.builder()
                .userId(userId)
                .jobId(jobId)
                .resumeId(resumeId)
                .stage(requiresLinkedInHandoff ? Application.Stage.PREPARED : Application.Stage.APPLIED)
                .appliedAt(requiresLinkedInHandoff ? null : now)
                .lastActivityAt(now)
                .build();

        application = applicationRepository.save(application);
        logEvent(application.getId(), requiresLinkedInHandoff ? "APPLICATION_PREPARED" : "APPLICATION_CREATED", "USER",
                Map.of("jobId", jobId.toString(), "resumeId", resumeId != null ? resumeId.toString() : ""));
        metricsService.recordApplicationCreated(resumeId != null ? "tailored_resume" : "manual");

        return application;
    }

    @Transactional(readOnly = true)
    public java.util.Optional<Application> findForUserAndJob(UUID userId, UUID jobId) {
        return applicationRepository.findByUserIdAndJobId(userId, jobId);
    }

    /** Creates or reuses a Beast Mode packet without counting RabbitMQ retries as new packets. */
    @Transactional
    public BeastModePreparation createPreparedForBeastMode(UUID userId, UUID jobId, UUID resumeId, UUID runId) {
        requireVisibleJob(userId, jobId);
        validateResumeReference(userId, jobId, resumeId);
        Application existing = applicationRepository.findByUserIdAndJobId(userId, jobId).orElse(null);
        if (existing != null) {
            if (existing.getStage() == Application.Stage.PREPARED) {
                boolean changed = false;
                if (resumeId != null && !resumeId.equals(existing.getResumeId())) {
                    existing.setResumeId(resumeId);
                    logEvent(existing.getId(), "APPLICATION_PACKET_RESUME_UPDATED", "AGENT:beast-mode",
                            Map.of("resumeId", resumeId.toString()));
                    changed = true;
                }
                if (runId != null && !runId.equals(existing.getBeastModeRunId())) {
                    existing.setBeastModeRunId(runId);
                    changed = true;
                }
                if (changed) {
                    existing.setLastActivityAt(Instant.now());
                    existing = applicationRepository.save(existing);
                }
            }
            // An APPLIED or later-stage application means the user or Copilot has already
            // progressed this job. A redelivered Beast Mode message must not create/submit again.
            return new BeastModePreparation(existing, false);
        }

        Instant now = Instant.now();
        Application application = Application.builder()
                .userId(userId)
                .jobId(jobId)
                .resumeId(resumeId)
                .beastModeRunId(runId)
                .stage(Application.Stage.PREPARED)
                .appliedAt(null)
                .lastActivityAt(now)
                .build();

        application = applicationRepository.save(application);
        logEvent(application.getId(), "APPLICATION_PREPARED", "AGENT:beast-mode",
                Map.of("jobId", jobId.toString(), "resumeId", resumeId != null ? resumeId.toString() : ""));
        // The new application and run counter commit in this same service transaction.
        if (runId != null) beastModeRunProgressService.incrementApplicationsCreated(runId);
        return new BeastModePreparation(application, true);
    }

    /** Backward-compatible preparation API for callers outside the Beast Mode worker. */
    @Transactional
    public Application createPrepared(UUID userId, UUID jobId, UUID resumeId) {
        return createPreparedForBeastMode(userId, jobId, resumeId, null).application();
    }

    @Transactional
    public void markAutomaticSubmissionAttempted(UUID userId, UUID jobId) {
        Application application = applicationRepository.findByUserIdAndJobId(userId, jobId)
                .orElseThrow(() -> new AuthException("APPLICATION_NOT_FOUND", "Prepared application not found"));
        if (applicationRepository.claimAutomaticSubmission(userId, jobId, Instant.now()) != 1) {
            throw new AuthException("AUTO_SUBMISSION_REQUIRES_REVIEW",
                    "Another application attempt has already started or this application is no longer prepared. Verify its outcome before retrying.");
        }
        logEvent(application.getId(), "AUTO_SUBMISSION_ATTEMPT_STARTED", "AGENT:beast-mode",
                Map.of("jobId", jobId.toString()));
    }

    @Transactional
    public Application recordExternalSubmission(UUID userId, UUID jobId, UUID resumeId, boolean automatic) {
        requireVisibleJob(userId, jobId);
        validateResumeReference(userId, jobId, resumeId);
        Application existing = applicationRepository.findByUserIdAndJobId(userId, jobId).orElse(null);
        if (existing != null) {
            if (existing.getStage() == Application.Stage.PREPARED) {
                Instant now = Instant.now();
                existing.setStage(Application.Stage.APPLIED);
                existing.setAppliedAt(now);
                existing.setLastActivityAt(now);
                if (resumeId != null) existing.setResumeId(resumeId);
                existing = applicationRepository.save(existing);
                logEvent(existing.getId(), "APPLICATION_SUBMITTED", automatic ? "AGENT:copilot-auto" : "USER:copilot",
                        Map.of("jobId", jobId.toString(), "resumeId", resumeId != null ? resumeId.toString() : ""));
                if (automatic && existing.getBeastModeRunId() != null) {
                    beastModeRunProgressService.incrementApplicationsSubmitted(existing.getBeastModeRunId());
                }
                metricsService.recordApplicationCreated(resumeId != null ? "tailored_resume" : "master_resume");
                return existing;
            }
            return existing;
        }

        Instant now = Instant.now();
        Application application = applicationRepository.save(Application.builder()
                .userId(userId).jobId(jobId).resumeId(resumeId)
                .stage(Application.Stage.APPLIED).appliedAt(now).lastActivityAt(now).build());
        logEvent(application.getId(), "APPLICATION_SUBMITTED", automatic ? "AGENT:copilot-auto" : "USER:copilot",
                Map.of("jobId", jobId.toString(), "resumeId", resumeId != null ? resumeId.toString() : ""));
        metricsService.recordApplicationCreated(resumeId != null ? "tailored_resume" : "master_resume");
        return application;
    }


    @Transactional
    public Application setFollowUpEmail(UUID userId, UUID applicationId, String email) {
        Application application = applicationRepository.findById(applicationId)
                .filter(a -> a.getUserId().equals(userId))
                .orElseThrow(() -> new AuthException("APPLICATION_NOT_FOUND", "Application not found"));
        application.setFollowupEmail(email == null || email.isBlank() ? null : email.trim());
        application.setLastActivityAt(Instant.now());
        application = applicationRepository.save(application);
        logEvent(applicationId, "FOLLOWUP_RECIPIENT_UPDATED", "USER", Map.of("email", email == null ? "" : email));
        return application;
    }

    @Transactional
    public Application updateStage(UUID userId, UUID applicationId, Application.Stage newStage, String note,
                                    java.math.BigDecimal salaryOffered) {
        Application application = applicationRepository.findById(applicationId)
                .filter(a -> a.getUserId().equals(userId))
                .orElseThrow(() -> new AuthException("APPLICATION_NOT_FOUND", "Application not found"));

        Application.Stage previousStage = application.getStage();
        Instant now = Instant.now();
        application.setStage(newStage);
        application.setLastActivityAt(now);
        if (newStage == Application.Stage.APPLIED && application.getAppliedAt() == null) {
            application.setAppliedAt(now);
        }
        if (note != null && !note.isBlank()) {
            application.setNotes(note);
        }
        if (salaryOffered != null) {
            application.setSalaryOffered(salaryOffered);
        }
        application = applicationRepository.save(application);

        Map<String, String> eventPayload = salaryOffered != null
                ? Map.of("from", previousStage.name(), "to", newStage.name(), "salaryOffered", salaryOffered.toString())
                : Map.of("from", previousStage.name(), "to", newStage.name());
        logEvent(applicationId, "STAGE_CHANGED", "USER", eventPayload);

        return application;
    }

    @Transactional(readOnly = true)
    public List<com.jobos.application.dto.ApplicationResponse> listResponsesForUser(UUID userId, Application.Stage stageFilter) {
        return applicationRepository.findResponsesForUser(userId, stageFilter);
    }

    @Transactional(readOnly = true)
    public List<Application> listForUser(UUID userId, Application.Stage stageFilter) {
        return stageFilter != null
                ? applicationRepository.findByUserIdAndStageOrderByLastActivityAtDesc(userId, stageFilter)
                : applicationRepository.findByUserIdOrderByLastActivityAtDesc(userId);
    }

    @Transactional(readOnly = true)
    public List<ApplicationEvent> timeline(UUID userId, UUID applicationId) {
        applicationRepository.findById(applicationId)
                .filter(a -> a.getUserId().equals(userId))
                .orElseThrow(() -> new AuthException("APPLICATION_NOT_FOUND", "Application not found"));

        return eventRepository.findByApplicationIdOrderByCreatedAtDesc(applicationId);
    }

    /** Every mutation goes through here — this is what makes application_events a trustworthy, append-only audit trail. */
    public void logEvent(UUID applicationId, String eventType, String actor, Map<String, String> payload) {
        ApplicationEvent event = ApplicationEvent.builder()
                .applicationId(applicationId)
                .eventType(eventType)
                .actor(actor)
                .payload(objectMapper.valueToTree(payload))
                .createdAt(Instant.now())
                .build();
        eventRepository.save(event);
    }

    private Job requireVisibleJob(UUID userId, UUID jobId) {
        return jobRepository.findVisibleById(jobId, userId)
                .orElseThrow(() -> new AuthException("JOB_NOT_FOUND", "Job not found."));
    }

    private void validateResumeReference(UUID userId, UUID jobId, UUID resumeId) {
        if (resumeId == null) return;
        Resume resume = resumeRepository.findByIdAndUserId(resumeId, userId)
                .orElseThrow(() -> new AuthException("RESUME_NOT_FOUND", "The selected resume was not found for this account"));
        if (resume.getType() == Resume.Type.TAILORED && !jobId.equals(resume.getJobId())) {
            throw new AuthException("RESUME_JOB_MISMATCH", "A tailored resume can only be used with the job it was prepared for");
        }
    }
}
