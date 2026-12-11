package com.jobos.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.application.entity.Application;
import com.jobos.application.repository.ApplicationEventRepository;
import com.jobos.application.repository.ApplicationRepository;
import com.jobos.automationprefs.entity.UserAutomationPreferences;
import com.jobos.automationprefs.service.AutomationPreferencesService;
import com.jobos.common.ai.AiHub;
import com.jobos.emailtracking.service.OutboundEmailService;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.notification.service.NotificationService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FollowUpReminderServiceTest {

    @Test
    void explicitlyEnabledFollowUpIsSentAutomaticallyToSavedRecipient() throws Exception {
        ApplicationRepository applications = mock(ApplicationRepository.class);
        ApplicationEventRepository events = mock(ApplicationEventRepository.class);
        JobRepository jobs = mock(JobRepository.class);
        AiHub aiHub = mock(AiHub.class);
        NotificationService notifications = mock(NotificationService.class);
        AutomationPreferencesService preferences = mock(AutomationPreferencesService.class);
        OutboundEmailService outbound = mock(OutboundEmailService.class);
        ApplicationService applicationService = mock(ApplicationService.class);
        ObjectMapper mapper = new ObjectMapper();

        UUID userId = UUID.randomUUID();
        UUID applicationId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        Instant lastActivity = Instant.now().minus(4, ChronoUnit.DAYS);
        Application application = Application.builder().id(applicationId).userId(userId).jobId(jobId)
                .stage(Application.Stage.APPLIED).followupEmail("recruiter@acme.com")
                .lastActivityAt(lastActivity).build();
        Job job = Job.builder().id(jobId).title("Backend Engineer").company("Acme")
                .applyUrl("https://careers.acme.com/jobs/123").description("Java role")
                .source("TEST").sourceJobId("123").scrapedAt(Instant.now())
                .createdAt(Instant.now()).updatedAt(Instant.now()).build();

        when(applications.findByLastActivityAtBeforeAndStageNotIn(any(Instant.class), any()))
                .thenReturn(List.of(application));
        when(jobs.findVisibleById(jobId, userId)).thenReturn(Optional.of(job));
        when(applications.findByIdAndUserId(applicationId,userId)).thenReturn(Optional.of(application));
        when(events.findByApplicationIdAndEventTypeOrderByCreatedAtDesc(applicationId, "FOLLOWUP_DRAFT_READY"))
                .thenReturn(List.of());
        when(aiHub.generateJson(any(), any(), any())).thenReturn(
                mapper.readTree("""
                        {"subject":"Following up","body":"Checking on next steps."}
                        """));
        when(preferences.getEntity(userId)).thenReturn(UserAutomationPreferences.builder()
                .userId(userId).autoSendFollowups(true).build());

        FollowUpReminderService service = new FollowUpReminderService(
                applications, events, jobs, aiHub, mapper, notifications, preferences, outbound, applicationService);

        service.generateDueFollowUps();

        verify(outbound).sendAndTrack(userId, applicationId, null, "FOLLOWUP_AUTO", "recruiter@acme.com",
                "Following up", "Checking on next steps.");
        verify(applicationService).logEvent(eq(applicationId), eq("FOLLOWUP_SENT_AUTO"), eq("AGENT:followup"), any());
        verify(notifications).create(eq(userId), eq("FOLLOW_UP_SENT"), any(), any(), eq("/applications"));
        org.mockito.Mockito.clearInvocations(outbound,aiHub);
        when(events.existsByApplicationIdAndEventType(applicationId,"RECRUITER_REPLY_RECEIVED")).thenReturn(true);
        service.generateDueFollowUps();
        org.mockito.Mockito.verifyNoInteractions(outbound,aiHub);
    }
}
