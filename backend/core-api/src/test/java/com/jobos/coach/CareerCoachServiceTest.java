package com.jobos.coach;

import com.jobos.application.repository.ApplicationRepository;
import com.jobos.coach.dto.SkillGapResponse;
import com.jobos.coach.repository.ChatMessageRepository;
import com.jobos.coach.service.CareerCoachService;
import com.jobos.common.ai.AiHub;
import com.jobos.jobs.entity.JobMatch;
import com.jobos.jobs.repository.JobMatchRepository;
import com.jobos.resume.repository.ResumeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CareerCoachServiceTest {

    private JobMatchRepository jobMatchRepository;
    private CareerCoachService careerCoachService;

    @BeforeEach
    void setUp() {
        jobMatchRepository = mock(JobMatchRepository.class);
        careerCoachService = new CareerCoachService(
                mock(AiHub.class),
                mock(ChatMessageRepository.class),
                mock(ResumeRepository.class),
                mock(ApplicationRepository.class),
                jobMatchRepository
        );
    }

    private JobMatch matchWithMissing(UUID userId, List<String> missing) {
        return JobMatch.builder()
                .id(UUID.randomUUID()).userId(userId).jobId(UUID.randomUUID())
                .atsScore(70).priority(JobMatch.Priority.YELLOW).status(JobMatch.Status.NEW)
                .missingSkills(missing).computedAt(Instant.now())
                .build();
    }

    @Test
    void ranksMissingSkillsByFrequencyAcrossScoredJobs() {
        UUID userId = UUID.randomUUID();
        List<JobMatch> matches = List.of(
                matchWithMissing(userId, List.of("Kubernetes", "Go")),
                matchWithMissing(userId, List.of("Kubernetes", "Rust")),
                matchWithMissing(userId, List.of("Kubernetes")),
                matchWithMissing(userId, List.of("Go"))
        );
        when(jobMatchRepository.findByUserIdOrderByAtsScoreDesc(userId)).thenReturn(matches);

        SkillGapResponse result = careerCoachService.skillGapAnalysis(userId);

        assertEquals(4, result.jobsAnalyzed());
        assertEquals("Kubernetes", result.topMissingSkills().get(0).skill());
        assertEquals(3, result.topMissingSkills().get(0).missingFromCount());
        assertEquals(75.0, result.topMissingSkills().get(0).missingFromPct()); // 3 of 4 jobs
    }

    @Test
    void returnsEmptyWhenNoJobsScoredYet() {
        UUID userId = UUID.randomUUID();
        when(jobMatchRepository.findByUserIdOrderByAtsScoreDesc(userId)).thenReturn(List.of());

        SkillGapResponse result = careerCoachService.skillGapAnalysis(userId);

        assertEquals(0, result.jobsAnalyzed());
        assertTrue(result.topMissingSkills().isEmpty());
    }
}
