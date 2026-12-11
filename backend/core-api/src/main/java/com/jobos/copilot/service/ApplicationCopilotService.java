package com.jobos.copilot.service;

import com.jobos.auth.entity.User;
import com.jobos.auth.repository.UserRepository;
import com.jobos.application.entity.Application;
import com.jobos.application.repository.ApplicationRepository;
import com.jobos.application.service.ApplicationService;
import com.jobos.automationprefs.service.AutomationPreferencesService;
import com.jobos.common.exception.AuthException;
import com.jobos.copilot.dto.AutomationSessionResponse;
import com.jobos.copilot.dto.StartProfileResumeSyncRequest;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeRepository;
import com.jobos.common.storage.ObjectStorageService;
import org.springframework.beans.factory.annotation.Value;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.web.client.RestClientResponseException;

/**
 * Application Copilot supports interactive review and explicitly opt-in Beast Mode submission.
 * Automatic submission can only be requested by the internal Beast Mode worker after it
 * reserves the user's daily quota and validates the employer-domain allowlist. Manual API
 * sessions always require an explicit user submit action.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ApplicationCopilotService {

    private final AutomationTransport automationTransport;
    private final ResumeRepository resumeRepository;
    private final com.jobos.coverletter.repository.CoverLetterRepository coverLetterRepository;
    @Value("${jobos.minio.cover-letter-bucket}") private String coverLetterBucket;
    private final JobRepository jobRepository;
    private final UserRepository userRepository;
    private final ApplicationRepository applicationRepository;
    private final ApplicationService applicationService;
    private final AutomationPreferencesService preferencesService;
    private final CopilotSessionRegistry sessionRegistry;
    private final ObjectStorageService objectStorageService;
    private final com.jobos.notification.service.NotificationService notificationService;
    @Value("${jobos.minio.resume-bucket}") private String resumeBucket;

    public AutomationSessionResponse startSession(UUID userId, UUID jobId, UUID requestedResumeId) {
        return startSession(userId, jobId, requestedResumeId, false);
    }

    public AutomationSessionResponse startProfileResumeSync(UUID userId, StartProfileResumeSyncRequest request) {
        Resume resume = resumeRepository.findByIdAndUserId(request.resumeId(), userId)
                .orElseThrow(() -> new AuthException("RESUME_NOT_FOUND", "Resume not found"));
        if (resume.getType() != Resume.Type.TAILORED || resume.getPdfObjectKey() == null || resume.getPdfObjectKey().isBlank()) {
            throw new AuthException("TAILORED_PDF_REQUIRED", "Choose a tailored resume with a compiled PDF before syncing a profile.");
        }
        String platform = request.platform().trim().toLowerCase(java.util.Locale.ROOT);
        String host;
        try { host = java.net.URI.create(request.profileUrl()).getHost(); } catch (Exception e) { throw new AuthException("INVALID_PROFILE_URL", "Enter a valid profile URL."); }
        host = host == null ? "" : host.toLowerCase(java.util.Locale.ROOT);
        boolean allowed = ("naukri".equals(platform) && (host.equals("naukri.com") || host.endsWith(".naukri.com")))
                || ("wellfound".equals(platform) && (host.equals("wellfound.com") || host.endsWith(".wellfound.com")));
        if (!allowed) throw new AuthException("PROFILE_PLATFORM_URL_MISMATCH", "The profile URL must belong to the selected supported platform.");
        byte[] pdf = objectStorageService.download(resumeBucket, resume.getPdfObjectKey());
        if (pdf.length > 8 * 1024 * 1024) throw new AuthException("RESUME_FILE_TOO_LARGE", "Tailored PDF exceeds the 8 MB upload limit");
        Map<String, Object> body = Map.of("ownerId", userId.toString(), "profileUrl", request.profileUrl(), "platform", platform,
                "resumeAttachment", Map.of("fileName", "JobOS-Resume-" + resume.getId() + ".pdf", "mimeType", "application/pdf",
                        "base64", java.util.Base64.getEncoder().encodeToString(pdf)));
        UUID device = automationTransport.prepareStart(userId);
        AutomationSessionResponse response = automationTransport.create(userId, device, "/automate/profile-sync/session", body);
        if (response == null) throw new IllegalStateException("Automation service returned an empty response");
        sessionRegistry.registerProfileResumeSync(userId, resume.getId(), response);
        return response;
    }

    public AutomationSessionResponse startSession(UUID userId, UUID jobId, UUID requestedResumeId, boolean requestAutoSubmit) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AuthException("USER_NOT_FOUND", "User not found"));

        Job job = jobRepository.findVisibleById(jobId, userId)
                .orElseThrow(() -> new AuthException("JOB_NOT_FOUND", "Job not found"));

        if (com.jobos.jobs.service.LinkedInJobLink.requiresManualHandoff(job.getApplyUrl())) {
            throw new AuthException("LINKEDIN_MANUAL_HANDOFF",
                    "Open LinkedIn directly to submit this application. You can prepare your resume and track the result in JobOS.");
        }
        var unresolved = sessionRegistry.unresolvedSubmission(userId,jobId);
        if (unresolved.isPresent()) {
            if (requestAutoSubmit) throw new AuthException("SUBMISSION_REQUIRES_REVIEW","Resolve the previous submission before starting another.");
            return unresolved.get();
        }
        Application existingApplication = applicationRepository.findByUserIdAndJobId(userId, jobId).orElse(null);
        if (existingApplication != null) {
            if (existingApplication.getStage() != Application.Stage.PREPARED) {
                throw new AuthException("APPLICATION_ALREADY_TRACKED",
                        "An application already exists for this job. Use the application tracker instead of starting another portal submission.");
            }
            if (existingApplication.getAutoSubmissionAttemptedAt() != null) {
                throw new AuthException("AUTO_SUBMISSION_REQUIRES_REVIEW",
                        "A previous automated submission attempt may have reached the employer portal. Verify its status before starting another session.");
            }
        } else if (requestAutoSubmit) {
            throw new AuthException("PREPARED_APPLICATION_REQUIRED",
                    "Beast Mode must create an application packet before automatic submission can start.");
        }

        Resume selectedResume;
        if (requestedResumeId != null) {
            selectedResume = resumeRepository
                    .findByIdAndUserIdAndJobIdAndType(requestedResumeId, userId, jobId, Resume.Type.TAILORED)
                    .orElseThrow(() -> new AuthException("TAILORED_RESUME_NOT_FOUND",
                            "The selected tailored resume does not belong to this user and job"));
        } else {
            selectedResume = resumeRepository
                    .findFirstByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(userId, Resume.Type.MASTER)
                    .orElseThrow(() -> new AuthException("NO_MASTER_RESUME", "Upload a master resume first"));
        }

        if (job.getApplyUrl() == null || job.getApplyUrl().isBlank()) {
            throw new AuthException("APPLICATION_URL_MISSING", "This job has no application URL. Open the employer website manually.");
        }

        Map<String, Object> resumeContext = buildResumeContext(selectedResume, user);
        Map<String, Object> jobContext = new java.util.HashMap<>();
        jobContext.put("title", job.getTitle());
        jobContext.put("company", job.getCompany());
        jobContext.put("description", job.getDescription() == null ? "" : job.getDescription());

        // requestAutoSubmit is used only by the internal Beast Mode worker after it has
        // atomically reserved the user's daily quota. Public API requests use the 3-arg
        // overload and can never enable automatic submission.
        if (requestAutoSubmit && !preferencesService.isReservedAutoSubmitAllowed(
                userId, job.getCompany(), job.getApplyUrl())) {
            throw new AuthException("AUTO_SUBMIT_PERMISSION_REVOKED",
                    "Automatic submission permission or its daily reservation is no longer valid.");
        }
        boolean autoSubmit = requestAutoSubmit;
        Map<String, Object> requestBody = new java.util.HashMap<>();
        requestBody.put("ownerId", userId.toString());
        requestBody.put("applicationUrl", job.getApplyUrl());
        requestBody.put("resume", resumeContext);
        requestBody.put("job", jobContext);
        requestBody.put("autoSubmit", autoSubmit);
        if (selectedResume.getPdfObjectKey() != null && !selectedResume.getPdfObjectKey().isBlank()) {
            byte[] pdf = objectStorageService.download(resumeBucket, selectedResume.getPdfObjectKey());
            if (pdf.length > 0 && pdf.length <= 8 * 1024 * 1024) {
                requestBody.put("resumeAttachment", Map.of(
                        "fileName", "JobOS-Resume-" + selectedResume.getId() + ".pdf",
                        "mimeType", "application/pdf",
                        "base64", java.util.Base64.getEncoder().encodeToString(pdf)));
            } else if (autoSubmit) {
                throw new AuthException("RESUME_FILE_TOO_LARGE", "Tailored PDF exceeds the 8 MB upload limit");
            }
        } else if (autoSubmit) {
            throw new AuthException("TAILORED_PDF_NOT_AVAILABLE", "A compiled tailored PDF is required for auto-submit");
        }

        // Scope the letter to the exact prepared application, user and job.
        if (existingApplication != null) {
            var letter = coverLetterRepository.findFirstByApplicationIdOrderByCreatedAtDesc(existingApplication.getId())
                    .filter(c -> userId.equals(c.getUserId()) && jobId.equals(c.getJobId())
                            && c.getStatus() == com.jobos.coverletter.entity.CoverLetter.Status.COMPLETE
                            && c.getPdfObjectKey() != null && !c.getPdfObjectKey().isBlank()).orElse(null);
            if (letter != null) {
                byte[] pdf = objectStorageService.download(coverLetterBucket, letter.getPdfObjectKey());
                if (pdf.length == 0 || pdf.length > 1024 * 1024) {
                    throw new AuthException("COVER_LETTER_SIZE_INVALID", "Cover letter PDF must be between 1 byte and 1 MB.");
                }
                requestBody.put("coverLetterAttachment", Map.of("fileName", "JobOS-Cover-Letter-" + letter.getId() + ".pdf",
                        "mimeType", "application/pdf", "base64", java.util.Base64.getEncoder().encodeToString(pdf)));
            } else if (autoSubmit) {
                throw new AuthException("COVER_LETTER_NOT_READY", "A completed cover letter PDF is required for automatic submission.");
            }
        }
        UUID device = automationTransport.prepareStart(userId, autoSubmit);
        if (autoSubmit) {
            // Persist the uncertainty marker only after local preflight checks have succeeded,
            // but before the remote browser can perform an employer-facing action.
            applicationService.markAutomaticSubmissionAttempted(userId, jobId);
        }

        AutomationSessionResponse response = automationTransport.create(userId, device, "/automate/session", requestBody);
        if (response == null) throw new IllegalStateException("Automation service returned an empty response");
        try {
            sessionRegistry.register(userId, jobId, selectedResume.getId(), response, autoSubmit);
        } catch (RuntimeException persistenceFailure) {
            // Do not leave an unowned live browser session if PostgreSQL could not record ownership.
            try {
                automationTransport.discard(userId, response.id());
            } catch (RuntimeException cleanupFailure) {
                log.warn("Could not close an unregistered Copilot browser session");
            }
            throw persistenceFailure;
        }
        persistAutomationStatus(userId, response.id(), response);
        if (autoSubmit && !"SUBMITTED".equals(response.status())) {
            try {
                notificationService.create(userId, "AUTO_SUBMIT_NEEDS_REVIEW",
                        "Application needs your attention", job.getTitle() + " at " + job.getCompany()
                                + " was not submitted automatically: " + response.message(),
                        "/copilot/" + jobId + "?sessionId=" + response.id());
            } catch (RuntimeException notificationFailure) {
                // Notification delivery is secondary; do not hide a successfully opened browser session.
                log.warn("Copilot session was created but its notification could not be saved");
            }
        }
        return response;
    }

    private void requireOwner(UUID userId, String sessionId) {
        sessionRegistry.requireActive(userId, sessionId);
    }

    private AutomationSessionResponse persistAutomationStatus(UUID userId, String sessionId,
                                                                 AutomationSessionResponse response) {
        if (response != null && response.status() != null) {
            if ("SUBMITTED".equals(response.status())) {
                sessionRegistry.recordSubmissionOnce(userId, sessionId, response);
            } else {
                sessionRegistry.updateStatus(userId, sessionId, response);
            }
        }
        return response;
    }

    private <T> T withSessionExpiryHandling(UUID userId, String sessionId, Supplier<T> action) {
        try {
            return action.get();
        } catch (AuthException ex) {
            if ("COPILOT_SESSION_EXPIRED".equals(ex.getErrorCode())) sessionRegistry.markExpired(userId,sessionId);
            throw ex;
        } catch (RestClientResponseException ex) {
            int status = ex.getStatusCode().value();
            if (status == 404 || status == 410) {
                sessionRegistry.markExpired(userId, sessionId);
                throw new AuthException("COPILOT_SESSION_EXPIRED",
                        "The browser session is no longer available. Start a new application session.");
            }
            throw ex;
        }
    }

    public AutomationSessionResponse getSession(UUID userId, String sessionId) {
        AutomationSessionResponse snapshot = sessionRegistry.getSnapshot(userId, sessionId);
        if (java.util.Set.of("SUBMITTED", "SUBMISSION_UNVERIFIED", "FAILED", "DISCARDED", "EXPIRED").contains(snapshot.status())) {
            return snapshot;
        }
        try {
            AutomationSessionResponse response = automationTransport.session(userId, sessionId, "GET", "", null);
            return persistAutomationStatus(userId, sessionId, response);
        } catch (AuthException ex) {
            if ("COPILOT_SESSION_EXPIRED".equals(ex.getErrorCode())) {
                sessionRegistry.markExpired(userId,sessionId);
                return sessionRegistry.getSnapshot(userId,sessionId);
            }
            throw ex;
        } catch (RestClientResponseException ex) {
            int status = ex.getStatusCode().value();
            if (status == 404 || status == 410) {
                sessionRegistry.markExpired(userId, sessionId);
                return sessionRegistry.getSnapshot(userId, sessionId);
            }
            throw ex;
        }
    }

    public AutomationSessionResponse continueSession(UUID userId, String sessionId) {
        requireOwner(userId, sessionId);
        return withSessionExpiryHandling(userId, sessionId, () -> {
            AutomationSessionResponse response = automationTransport.session(userId, sessionId, "POST", "/continue", null);
            return persistAutomationStatus(userId, sessionId, response);
        });
    }

    public AutomationSessionResponse refillField(UUID userId, String sessionId, String selector, String value) {
        requireOwner(userId, sessionId);
        return withSessionExpiryHandling(userId, sessionId, () -> {
            AutomationSessionResponse response = automationTransport.session(userId, sessionId, "POST", "/refill", Map.of("selector", selector, "value", value));
            return persistAutomationStatus(userId, sessionId, response);
        });
    }

    /**
     * Proxies a user-initiated interaction into the short-lived isolated browser. The request
     * body is never logged or persisted, so authentication secrets remain only in the live
     * Playwright context and the destination site.
     */
    public AutomationSessionResponse interact(UUID userId, String sessionId, Map<String, Object> action) {
        requireOwner(userId, sessionId);
        return withSessionExpiryHandling(userId, sessionId, () -> {
            AutomationSessionResponse response = automationTransport.session(userId, sessionId, "POST", "/interaction", action);
            return persistAutomationStatus(userId, sessionId, response);
        });
    }

    public AutomationSessionResponse uploadProfileResume(UUID userId, String sessionId) {
        requireOwner(userId, sessionId);
        return withSessionExpiryHandling(userId, sessionId, () -> {
            AutomationSessionResponse response = automationTransport.session(userId, sessionId, "POST", "/profile-resume-upload", null);
            return persistAutomationStatus(userId, sessionId, response);
        });
    }

    /** Explicit user action only; never called implicitly by a background workflow. */
    public AutomationSessionResponse submit(UUID userId, String sessionId) {
        sessionRegistry.beginManualSubmission(userId,sessionId);
        try {
            AutomationSessionResponse response = automationTransport.session(userId, sessionId, "POST", "/submit", null);
            if (response != null && "SUBMITTED".equals(response.status())) return persistAutomationStatus(userId,sessionId,response);
            return sessionRegistry.retainUnverified(userId,sessionId);
        } catch (RuntimeException failure) {
            log.warn("Submission outcome requires reconciliation for session {} ({})",sessionId,failure.getClass().getSimpleName());
            return sessionRegistry.retainUnverified(userId,sessionId);
        }
    }

    /** User verifies the employer portal manually when JobOS could not recognize a receipt. */
    public void confirmSubmission(UUID userId, String sessionId) {
        sessionRegistry.recordSubmissionOnce(userId, sessionId, null);
        cleanupConfirmedBrowser(userId,sessionId);
    }

    public void resolveNotSubmitted(UUID userId,String sessionId) {
        sessionRegistry.resolveNotSubmitted(userId,sessionId);
        cleanupConfirmedBrowser(userId,sessionId);
    }

    private void cleanupConfirmedBrowser(UUID userId,String sessionId) {
        try { automationTransport.discard(userId,sessionId); }
        catch (RuntimeException cleanupFailure) { log.warn("Browser session cleanup deferred ({})",cleanupFailure.getClass().getSimpleName()); }
    }

    public void discard(UUID userId, String sessionId) {
        requireOwner(userId, sessionId);
        withSessionExpiryHandling(userId, sessionId, () -> { automationTransport.discard(userId, sessionId); return null; });
        sessionRegistry.markDiscarded(userId, sessionId);
    }

    /**
     * Every field here now actually gets populated - phone/LinkedIn/GitHub/portfolio/work
     * authorization/notice period come from the user's profile (Settings page), and
     * yearsExperience comes from the master resume's own LLM extraction. Previously only
     * fullName/email/rawText/skills were ever set, meaning the automation service's
     * deterministic-answer logic for the other fields (see automation/src/answerGenerator.ts)
     * silently had nothing to work with on every single Copilot session.
     */
    private Map<String, Object> buildResumeContext(Resume masterResume, User user) {
        List<String> skills = new ArrayList<>();
        Integer yearsExperience = null;
        var extracted = masterResume.getExtractedJson();
        if (extracted != null) {
            if (extracted.has("skills")) {
                extracted.get("skills").forEach(node -> skills.add(node.asText()));
            }
            if (extracted.has("yearsExperience") && !extracted.get("yearsExperience").isNull()) {
                yearsExperience = extracted.get("yearsExperience").asInt();
            }
        }

        Map<String, Object> context = new java.util.HashMap<>();
        context.put("fullName", user.getFullName());
        context.put("email", user.getEmail());
        context.put("rawText", masterResume.getRawText());
        context.put("skills", skills);
        if (user.getPhone() != null) context.put("phone", user.getPhone());
        if (user.getLinkedinUrl() != null) context.put("linkedinUrl", user.getLinkedinUrl());
        if (user.getGithubUrl() != null) context.put("githubUrl", user.getGithubUrl());
        if (user.getPortfolioUrl() != null) context.put("portfolioUrl", user.getPortfolioUrl());
        if (user.getWorkAuthorization() != null) context.put("workAuthorization", user.getWorkAuthorization());
        if (user.getNoticePeriodDays() != null) context.put("noticePeriodDays", user.getNoticePeriodDays());
        if (yearsExperience != null) context.put("yearsExperience", yearsExperience);

        return context;
    }
}
