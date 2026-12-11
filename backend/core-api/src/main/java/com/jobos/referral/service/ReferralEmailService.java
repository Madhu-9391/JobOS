package com.jobos.referral.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.common.ai.AiCallContext;
import com.jobos.common.ai.AiHub;
import com.jobos.common.ai.AiTaskType;
import com.jobos.common.email.EmailService;
import com.jobos.common.exception.AuthException;
import com.jobos.application.entity.Application;
import com.jobos.application.repository.ApplicationRepository;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.referral.entity.Contact;
import com.jobos.referral.entity.ReferralEmail;
import com.jobos.referral.repository.ContactRepository;
import com.jobos.referral.repository.ReferralEmailRepository;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class ReferralEmailService {

    private static final String REFERRAL_SYSTEM_PROMPT = """
            You write a warm, brief, specific referral-request email to someone at a company
            the sender wants to work for. Reference the sender's real, relevant background
            (given below) and the specific role. Keep it under 150 words, make it easy to say
            yes to (a short specific ask, not "let's catch up"), and don't be obsequious.
            Respond with ONLY a JSON object, no markdown, no commentary:
            {"subject": "string", "body": "string"}
            """;

    private final AiHub aiHub;
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    private final ContactRepository contactRepository;
    private final ReferralEmailRepository referralEmailRepository;
    private final ApplicationRepository applicationRepository;
    private final JobRepository jobRepository;
    private final ResumeRepository resumeRepository;
    private final com.jobos.emailtracking.service.OutboundEmailService outboundEmailService;
    private final com.jobos.common.metrics.MetricsService metricsService;
    private final com.jobos.notification.service.NotificationService notificationService;
    private final com.jobos.beastmode.service.BeastModeRunProgressService runProgressService;

    @Value("${jobos.public-base-url}")
    private String publicBaseUrl;

    public record BeastModeReferral(ReferralEmail email, boolean created) { }

    @Transactional
    public BeastModeReferral generateDraftForBeastMode(UUID userId, UUID contactId, UUID jobId, UUID applicationId, UUID runId) {
        ReferralEmail previous = referralEmailRepository
                .findFirstByApplicationIdAndContactIdOrderByCreatedAtDesc(applicationId, contactId).orElse(null);
        boolean created = previous == null || previous.getStatus() == ReferralEmail.Status.FAILED;
        ReferralEmail email = generateDraft(userId, contactId, jobId, applicationId);
        if (created && runId != null) runProgressService.incrementReferralsDrafted(runId);
        return new BeastModeReferral(email, created);
    }

    @Transactional
    public ReferralEmail generateDraft(UUID userId, UUID contactId, UUID jobId, UUID applicationId) {
        Contact contact = contactRepository.findByIdAndUserIdAndActiveTrue(contactId, userId)
                .orElseThrow(() -> new AuthException("CONTACT_NOT_FOUND", "Contact not found"));

        Job job = jobRepository.findVisibleById(jobId, userId)
                .orElseThrow(() -> new AuthException("JOB_NOT_FOUND", "Job not found"));

        if (applicationId != null) {
            Application application = applicationRepository.findByIdAndUserId(applicationId, userId)
                    .orElseThrow(() -> new AuthException("APPLICATION_NOT_FOUND", "Application not found"));
            if (!jobId.equals(application.getJobId())) {
                throw new AuthException("REFERRAL_JOB_MISMATCH", "The selected application does not belong to this job");
            }
        }

        ReferralEmail previous = referralEmailRepository
                .findFirstByApplicationIdAndContactIdOrderByCreatedAtDesc(applicationId, contactId).orElse(null);
        if (previous != null && previous.getStatus() != ReferralEmail.Status.FAILED) {
            return previous; // RabbitMQ redelivery must not draft/send to the same contact twice.
        }

        Resume masterResume = resumeRepository
                .findFirstByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(userId, Resume.Type.MASTER)
                .orElseThrow(() -> new AuthException("NO_MASTER_RESUME", "Upload a master resume first"));

        String userPrompt = """
                SENDER'S BACKGROUND (from their resume):
                %s

                CONTACT: %s, %s at %s

                TARGET ROLE: %s at %s
                JOB DESCRIPTION EXCERPT: %s
                """.formatted(
                masterResume.getRawText(),
                contact.getName(), contact.getRole() != null ? contact.getRole() : "employee", contact.getCompany(),
                job.getTitle(), job.getCompany(),
                job.getDescription() == null ? "" : job.getDescription().substring(0, Math.min(600, job.getDescription().length()))
        );

        JsonNode draft = aiHub.generateJson(AiCallContext.of(AiTaskType.REFERRAL_DRAFT, userId), REFERRAL_SYSTEM_PROMPT, userPrompt);

        ReferralEmail referralEmail = ReferralEmail.builder()
                .contactId(contactId)
                .applicationId(applicationId)
                .subject(draft.path("subject").asText("Quick referral question"))
                .body(draft.path("body").asText(""))
                .status(ReferralEmail.Status.DRAFT)
                .trackingPixelId(UUID.randomUUID())
                .createdAt(Instant.now())
                .build();

        return referralEmailRepository.save(referralEmail);
    }

    /**
     * Sends a referral email. Manual sends follow the review UI. Automatic sends are only
     * invoked by Beast Mode after the owner explicitly enables auto-send and the contact has
     * a provider-verified work address with a confidence score of at least 0.90.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public ReferralEmail send(UUID userId, UUID referralEmailId, String finalSubject, String finalBody) {
        ReferralEmail referralEmail = referralEmailRepository.findById(referralEmailId)
                .orElseThrow(() -> new AuthException("REFERRAL_NOT_FOUND", "Referral email not found"));

        Contact contact = contactRepository.findByIdAndUserIdAndActiveTrue(referralEmail.getContactId(), userId)
                .orElseThrow(() -> new AuthException("CONTACT_NOT_FOUND", "Contact not found"));

        if (referralEmail.getApplicationId() != null) {
            applicationRepository.findByIdAndUserId(referralEmail.getApplicationId(), userId)
                    .orElseThrow(() -> new AuthException("APPLICATION_NOT_FOUND", "Application not found"));
        }
        if (finalSubject == null || finalSubject.isBlank() || finalSubject.length() > 500
                || finalBody == null || finalBody.isBlank() || finalBody.length() > 50_000) {
            throw new AuthException("INVALID_REFERRAL_CONTENT", "Enter a subject up to 500 characters and a message up to 50,000 characters");
        }
        if (contact.getEmail() == null || contact.getEmail().isBlank()) {
            throw new AuthException("CONTACT_HAS_NO_EMAIL", "This contact has no email on file yet");
        }
        if (referralEmail.getStatus() != ReferralEmail.Status.DRAFT && referralEmail.getStatus() != ReferralEmail.Status.FAILED) {
            return referralEmail;
        }
        if (referralEmailRepository.claimDelivery(referralEmailId, userId, finalSubject, finalBody) == 0) {
            throw new AuthException("REFERRAL_ALREADY_CLAIMED", "Another send attempt already claimed this referral. Refresh its delivery status.");
        }

        String bodyWithTrackingPixel = finalBody
                + "<img src=\"" + publicBaseUrl + "/api/track/pixel/" + referralEmail.getTrackingPixelId()
                + ".png\" width=\"1\" height=\"1\" style=\"display:none\" alt=\"\" />";

        ReferralEmail.Status outcome;
        Instant sentAt = null;
        try {
            outboundEmailService.sendAndTrack(userId, referralEmail.getApplicationId(), referralEmail.getId(),
                    "REFERRAL", contact.getEmail(), finalSubject, bodyWithTrackingPixel);
            outcome = ReferralEmail.Status.SENT;
            sentAt = Instant.now();
        } catch (EmailService.EmailSendException e) {
            outcome = e.isDeliveryUncertain() ? ReferralEmail.Status.SEND_UNCONFIRMED : ReferralEmail.Status.FAILED;
            log.warn("Referral email delivery failed for referral {} and user {}.", referralEmailId, userId);
        }

        if (referralEmailRepository.finishDelivery(referralEmailId, outcome, sentAt, bodyWithTrackingPixel) != 1) {
            throw new AuthException("REFERRAL_ALREADY_CLAIMED", "Referral status changed during delivery. Refresh its status.");
        }
        metricsService.recordReferralSent(outcome.name());
        referralEmail.setStatus(outcome);
        referralEmail.setSentAt(sentAt);
        referralEmail.setSubject(finalSubject);
        referralEmail.setBody(bodyWithTrackingPixel);
        return referralEmail;
    }

    /** Called by the pixel-tracking endpoint (unauthenticated, hit by the recipient's email client). */
    @Transactional
    public void recordOpen(UUID trackingPixelId) {
        referralEmailRepository.findByTrackingPixelId(trackingPixelId).ifPresent(referralEmail -> {
            if (referralEmail.getStatus() == ReferralEmail.Status.SENT) {
                referralEmail.setStatus(ReferralEmail.Status.OPENED);
                referralEmail.setOpenedAt(Instant.now());
                referralEmailRepository.save(referralEmail);

                contactRepository.findById(referralEmail.getContactId()).ifPresent(contact ->
                        notificationService.create(contact.getUserId(), "REFERRAL_OPENED",
                                contact.getName() + " opened your referral request",
                                "at " + contact.getCompany(), "/contacts"));
            }
        });
    }
}
