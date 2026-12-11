package com.jobos.application.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.application.entity.Application;
import com.jobos.application.entity.ApplicationEvent;
import com.jobos.application.repository.ApplicationEventRepository;
import com.jobos.application.repository.ApplicationRepository;
import com.jobos.common.ai.AiCallContext;
import com.jobos.common.ai.AiHub;
import com.jobos.common.ai.AiTaskType;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Scans for applications that have gone quiet (no stage change / activity) for 3, 7, or 14
 * days and drafts a follow-up email via the LLM. Automatic sending is disabled by default;
 * it occurs only when the user opts in and explicitly saves a recipient address for that
 * application. Otherwise the service creates an editable draft notification.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class FollowUpReminderService {

    private static final List<Integer> FOLLOWUP_THRESHOLDS_DAYS = List.of(3, 7, 14);
    private static final List<Application.Stage> EXCLUDED_STAGES =
            List.of(Application.Stage.PREPARED, Application.Stage.OFFER, Application.Stage.REJECTED, Application.Stage.GHOSTED);

    private static final String FOLLOWUP_SYSTEM_PROMPT = """
            You write a brief, professional follow-up email checking on the status of a job
            application. Keep it under 120 words, warm but not desperate, reaffirm interest,
            and ask a specific, easy-to-answer question about next steps. Respond with ONLY a
            JSON object, no markdown, no commentary: {"subject": "string", "body": "string"}
            """;

    private final ApplicationRepository applicationRepository;
    private final ApplicationEventRepository eventRepository;
    private final JobRepository jobRepository;
    private final AiHub aiHub;
    private final ObjectMapper objectMapper;
    private final com.jobos.notification.service.NotificationService notificationService;
    private final com.jobos.automationprefs.service.AutomationPreferencesService preferencesService;
    private final com.jobos.emailtracking.service.OutboundEmailService outboundEmailService;
    private final ApplicationService applicationService;

    @Scheduled(cron = "0 0 9 * * *") // once daily at 9am server time
    public void generateDueFollowUps() {
        Instant cutoff = Instant.now().minus(Duration.ofDays(FOLLOWUP_THRESHOLDS_DAYS.get(0)));
        List<Application> stale = applicationRepository
                .findByLastActivityAtBeforeAndStageNotIn(cutoff, EXCLUDED_STAGES);

        for (Application application : stale) {
            if (application.getLastActivityAt() == null || hasReply(application.getId())) continue;
            long inactiveDays = Duration.between(application.getLastActivityAt(), Instant.now()).toDays();
            // Pick one threshold per application per scheduler run. If an application first
            // becomes visible to this scheduler at day 14, do not send three emails at once.
            int thresholdDays = FOLLOWUP_THRESHOLDS_DAYS.stream()
                    .filter(days -> inactiveDays >= days)
                    .max(Integer::compareTo).orElse(0);
            if (thresholdDays == 0 || alreadyDraftedForThreshold(application.getId(), thresholdDays)) continue;
            try {
                draftFollowUp(application, thresholdDays);
            } catch (Exception e) {
                log.warn("Failed to draft follow-up for application {}: {}",
                        application.getId(), e.getMessage());
            }
        }
    }

    private boolean hasReply(UUID id) { return eventRepository.existsByApplicationIdAndEventType(id,"RECRUITER_REPLY_RECEIVED"); }

    private boolean alreadyDraftedForThreshold(UUID applicationId, int thresholdDays) {
        return eventRepository
                .findByApplicationIdAndEventTypeOrderByCreatedAtDesc(applicationId, "FOLLOWUP_DRAFT_READY")
                .stream()
                .anyMatch(e -> e.getPayload() != null
                        && e.getPayload().has("thresholdDays")
                        && e.getPayload().get("thresholdDays").asInt() == thresholdDays);
    }

    private void draftFollowUp(Application application, int thresholdDays) {
        Job job = jobRepository.findVisibleById(application.getJobId(), application.getUserId()).orElse(null);
        if (job == null) return;

        String userPrompt = "Job title: %s\nCompany: %s\nDays since last activity: %d\nCurrent stage: %s".formatted(
                job.getTitle(), job.getCompany(), thresholdDays, application.getStage());

        JsonNode draft;
        try {
            draft = aiHub.generateJson(AiCallContext.of(AiTaskType.FOLLOWUP_DRAFT, application.getUserId()), FOLLOWUP_SYSTEM_PROMPT, userPrompt);
        } catch (com.jobos.common.ai.AiProvider.AiProviderException unavailable) {
            draft = objectMapper.createObjectNode().put("subject","Application follow-up: "+job.getTitle())
                    .put("body","Hello, I am following up on my application for the "+job.getTitle()+" role at "+job.getCompany()+". I remain interested and would appreciate any update on the next steps. Thank you for your time.");
        }
        if(draft==null || draft.path("body").asText("").isBlank() || hasReply(application.getId())) return;
        var current=applicationRepository.findByIdAndUserId(application.getId(),application.getUserId()).orElse(null);
        if(current==null||EXCLUDED_STAGES.contains(current.getStage())||!Objects.equals(current.getLastActivityAt(),application.getLastActivityAt())) return;

        ApplicationEvent event = ApplicationEvent.builder()
                .applicationId(application.getId())
                .eventType("FOLLOWUP_DRAFT_READY")
                .actor("AGENT:followup")
                .payload(objectMapper.valueToTree(Map.of(
                        "thresholdDays", thresholdDays,
                        "subject", draft.path("subject").asText(""),
                        "body", draft.path("body").asText("")
                )))
                .createdAt(Instant.now())
                .build();
        eventRepository.save(event);
        var preferences = preferencesService.getEntity(application.getUserId());
        String recipient = current.getFollowupEmail();
        if (preferences.isAutoSendFollowups() && recipient != null && !recipient.isBlank() && !hasReply(application.getId())) {
            try {
                outboundEmailService.sendAndTrack(application.getUserId(), application.getId(), null,
                        "FOLLOWUP_AUTO", recipient, draft.path("subject").asText("Application follow-up"),
                        draft.path("body").asText(""));
                applicationService.logEvent(application.getId(), "FOLLOWUP_SENT_AUTO", "AGENT:followup",
                        Map.of("toEmail", recipient, "thresholdDays", String.valueOf(thresholdDays)));
                notificationService.create(application.getUserId(), "FOLLOW_UP_SENT",
                        "Automatic follow-up sent", "A " + thresholdDays + "-day follow-up was sent to " + recipient,
                        "/applications");
            } catch (Exception sendFailure) {
                applicationService.logEvent(application.getId(), "FOLLOWUP_SEND_FAILED", "AGENT:followup",
                        Map.of("toEmail", recipient, "thresholdDays", String.valueOf(thresholdDays),
                                "error", Objects.toString(sendFailure.getMessage(), "Email delivery failed")));
                notificationService.create(application.getUserId(), "FOLLOW_UP_SEND_FAILED",
                        "Automatic follow-up failed", "The " + thresholdDays + "-day follow-up could not be sent. Review the saved draft and email settings.",
                        "/applications");
            }
        } else {
            notificationService.create(application.getUserId(), "FOLLOW_UP_READY",
                    "Follow-up ready for " + job.getTitle() + " at " + job.getCompany(),
                    "A " + thresholdDays + "-day follow-up draft is ready to review and edit.",
                    "/applications");
        }

        log.info("Drafted {}-day follow-up for application {}", thresholdDays, application.getId());
    }
}
