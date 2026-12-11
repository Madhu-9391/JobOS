package com.jobos.prediction;

import com.jobos.application.entity.Application;
import com.jobos.application.repository.ApplicationEventRepository;
import com.jobos.application.repository.ApplicationRepository;
import com.jobos.common.exception.AuthException;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.entity.JobMatch;
import com.jobos.jobs.repository.JobMatchRepository;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.prediction.dto.InterviewPredictionResponse;
import com.jobos.prediction.service.InterviewPredictionService;
import com.jobos.referral.repository.ContactRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class InterviewPredictionServiceTest {

    private JobMatchRepository jobMatchRepository;
    private JobRepository jobRepository;
    private ApplicationRepository applicationRepository;
    private ContactRepository contactRepository;
    private InterviewPredictionService predictionService;

    @BeforeEach
    void setUp() {
        jobMatchRepository = mock(JobMatchRepository.class);
        jobRepository = mock(JobRepository.class);
        applicationRepository = mock(ApplicationRepository.class);
        ApplicationEventRepository eventRepository = mock(ApplicationEventRepository.class);
        contactRepository = mock(ContactRepository.class);

        when(eventRepository.findByApplicationIdAndEventTypeOrderByCreatedAtDesc(any(), any()))
                .thenReturn(List.of());

        predictionService = new InterviewPredictionService(
                jobMatchRepository, jobRepository, applicationRepository, eventRepository, contactRepository);
    }

    @Test
    void withNoHistoryConfidenceIsZeroAndNoteExplainsWhy() {
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();

        JobMatch match = JobMatch.builder()
                .id(UUID.randomUUID()).userId(userId).jobId(jobId)
                .atsScore(80).priority(JobMatch.Priority.GREEN).status(JobMatch.Status.NEW)
                .resumeMatchPct(BigDecimal.valueOf(75)).missingSkills(List.of("Kubernetes"))
                .computedAt(Instant.now()).build();

        when(jobMatchRepository.findByUserIdAndJobId(userId, jobId)).thenReturn(Optional.of(match));
        when(jobRepository.findVisibleById(jobId, userId)).thenReturn(Optional.of(
                Job.builder().id(jobId).company("Acme").build()));
        when(applicationRepository.findByUserIdOrderByLastActivityAtDesc(userId)).thenReturn(List.of());
        when(contactRepository.findByUserIdAndCompanyFuzzy(any(), any())).thenReturn(List.of());

        InterviewPredictionResponse result = predictionService.predict(userId, jobId);

        assertEquals(0, result.confidencePct());
        assertTrue(result.confidenceNote().contains("No tracked applications"));
        assertNull(result.expectedResponseDays());
        assertTrue(result.recommendations().stream().anyMatch(r -> r.contains("Kubernetes")));
        assertTrue(result.recommendations().stream().anyMatch(r -> r.contains("Acme")));
    }

    @Test
    void confidenceScalesWithApplicationHistoryUpToCapAt100() {
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();

        JobMatch match = JobMatch.builder()
                .id(UUID.randomUUID()).userId(userId).jobId(jobId)
                .atsScore(90).priority(JobMatch.Priority.GREEN).status(JobMatch.Status.NEW)
                .resumeMatchPct(BigDecimal.valueOf(95)).missingSkills(List.of())
                .computedAt(Instant.now()).build();

        List<Application> fifteenApplications = new java.util.ArrayList<>();
        for (int i = 0; i < 15; i++) {
            fifteenApplications.add(Application.builder()
                    .id(UUID.randomUUID()).userId(userId).jobId(UUID.randomUUID())
                    .stage(Application.Stage.APPLIED)
                    .appliedAt(Instant.now()).lastActivityAt(Instant.now()).build());
        }

        when(jobMatchRepository.findByUserIdAndJobId(userId, jobId)).thenReturn(Optional.of(match));
        when(jobRepository.findVisibleById(jobId, userId)).thenReturn(Optional.of(Job.builder().id(jobId).company("Acme").build()));
        when(applicationRepository.findByUserIdOrderByLastActivityAtDesc(userId)).thenReturn(fifteenApplications);
        when(contactRepository.findByUserIdAndCompanyFuzzy(any(), any())).thenReturn(List.of());

        InterviewPredictionResponse result = predictionService.predict(userId, jobId);

        // 15 applications * 10 per application = 150, capped at 100 - never exceeds the cap.
        assertEquals(100, result.confidencePct());
    }


    @Test
    void throwsWhenJobIsNotVisibleToTheUserEvenIfAJobMatchExists() {
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        JobMatch match = JobMatch.builder().id(UUID.randomUUID()).userId(userId).jobId(jobId)
                .atsScore(80).priority(JobMatch.Priority.GREEN).status(JobMatch.Status.NEW)
                .resumeMatchPct(BigDecimal.valueOf(80)).computedAt(Instant.now()).build();
        when(jobMatchRepository.findByUserIdAndJobId(userId, jobId)).thenReturn(Optional.of(match));
        when(jobRepository.findVisibleById(jobId, userId)).thenReturn(Optional.empty());

        assertThrows(AuthException.class, () -> predictionService.predict(userId, jobId));
    }

    @Test
    void throwsWhenJobHasNotBeenScoredForThisUser() {
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        when(jobMatchRepository.findByUserIdAndJobId(userId, jobId)).thenReturn(Optional.empty());

        assertThrows(AuthException.class, () -> predictionService.predict(userId, jobId));
    }
}
