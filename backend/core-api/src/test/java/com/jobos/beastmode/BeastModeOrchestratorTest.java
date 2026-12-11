package com.jobos.beastmode;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.auth.entity.User;
import com.jobos.auth.repository.UserRepository;
import com.jobos.beastmode.entity.BeastModeRun;
import com.jobos.beastmode.outbox.BeastModeOutboxRepository;
import com.jobos.beastmode.repository.BeastModeRunRepository;
import com.jobos.beastmode.service.BeastModeOrchestrator;
import com.jobos.jobs.entity.JobMatch;
import com.jobos.jobs.repository.JobMatchRepository;
import com.jobos.notification.service.NotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BeastModeOrchestratorTest {

    private UserRepository userRepository;
    private JobMatchRepository jobMatchRepository;
    private BeastModeRunRepository beastModeRunRepository;
    private BeastModeOutboxRepository outboxRepository;
    private BeastModeOrchestrator orchestrator;
    private final com.jobos.discovery.repository.DiscoveryRunRepository imports = mock(com.jobos.discovery.repository.DiscoveryRunRepository.class);

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        jobMatchRepository = mock(JobMatchRepository.class);
        beastModeRunRepository = mock(BeastModeRunRepository.class);
        outboxRepository = mock(BeastModeOutboxRepository.class);

        orchestrator = new BeastModeOrchestrator(
                userRepository, jobMatchRepository, beastModeRunRepository, outboxRepository, new ObjectMapper(),
                mock(com.jobos.common.metrics.MetricsService.class), mock(NotificationService.class),
                mock(com.jobos.beastmode.service.BeastModeRunProgressService.class), imports);

        when(beastModeRunRepository.save(any())).thenAnswer(inv -> {
            BeastModeRun run = inv.getArgument(0);
            if (run.getId() == null) run.setId(UUID.randomUUID());
            return run;
        });
        when(userRepository.findActiveByIdForUpdate(any())).thenAnswer(inv ->
                userRepository.findById(inv.getArgument(0)));
        when(jobMatchRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private JobMatch match(UUID userId, int atsScore) {
        return JobMatch.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .jobId(UUID.randomUUID())
                .atsScore(atsScore)
                .priority(JobMatch.Priority.GREEN)
                .status(JobMatch.Status.NEW)
                .computedAt(Instant.now())
                .build();
    }

    @Test
    void stopsQueueingOnceDailyApplicationCapIsReached() {
        UUID userId = UUID.randomUUID();
        // Default config: maxApplicationsPerDay = 5 (see BeastModeConfig.defaults())
        User user = User.builder().id(userId).email("a@b.com").fullName("A").beastModeConfig(new ObjectMapper().createObjectNode()).build();
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));

        List<JobMatch> sevenCandidates = List.of(
                match(userId, 90), match(userId, 88), match(userId, 87), match(userId, 85),
                match(userId, 82), match(userId, 80), match(userId, 76)
        );
        when(jobMatchRepository
                .findEligibleBeastModeCandidates(
                        eq(userId), eq(JobMatch.Status.NEW), eq(75)))
                .thenReturn(sevenCandidates);

        BeastModeRun run = orchestrator.triggerRun(userId, null, List.of(), List.of());

        assertEquals(7, run.getJobsScanned());
        assertEquals(5, run.getJobsQueuedForTailoring()); // capped at default maxApplicationsPerDay=5
        assertNotNull(run.getErrors());
        assertTrue(run.getErrors().isArray());
        verify(outboxRepository, times(5)).save(any());
    }

    @Test
    void waitsForImportAndScoringThenQueuesExactlyOnce() {
        UUID userId = UUID.randomUUID();

        UUID importId = UUID.randomUUID();
        when(userRepository.findById(userId)).thenReturn(Optional.of(User.builder().id(userId).build()));
        var run = orchestrator.triggerRun(userId, null, List.of(importId), List.of());
        assertEquals(BeastModeRun.Status.DISCOVERING, run.getStatus());
        when(beastModeRunRepository.findByIdForUpdate(run.getId())).thenReturn(Optional.of(run));
        var imported = com.jobos.discovery.entity.DiscoveryRun.builder().id(importId).userId(userId)
                .status(com.jobos.discovery.entity.DiscoveryRun.Status.SUCCEEDED)
                .scoringStatus(com.jobos.discovery.entity.DiscoveryRun.ScoringStatus.RUNNING).finishedAt(Instant.now()).build();
        when(imports.findByIdAndUserId(importId, userId)).thenReturn(Optional.of(imported));
        orchestrator.resumeAfterDiscovery(userId, run.getId());
        verifyNoInteractions(outboxRepository, jobMatchRepository);
        imported.setScoringStatus(com.jobos.discovery.entity.DiscoveryRun.ScoringStatus.COMPLETED);
        when(jobMatchRepository.findEligibleBeastModeCandidates(userId, JobMatch.Status.NEW, 75))
                .thenReturn(List.of(match(userId, 90)));
        orchestrator.resumeAfterDiscovery(userId, run.getId());
        orchestrator.resumeAfterDiscovery(userId, run.getId());
        verify(outboxRepository).save(any());
        assertEquals(1, run.getJobsQueuedForTailoring());
    }

    @Test
    void failedImportIsRecordedOnTheOriginalRunWhenNoEligibleJobsRemain() {
        UUID userId = UUID.randomUUID();
        UUID importId = UUID.randomUUID();
        var user = User.builder().id(userId).build();
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        var run = BeastModeRun.builder().id(UUID.randomUUID()).userId(userId)
                .status(BeastModeRun.Status.DISCOVERING).discoveryRunIds(new UUID[]{importId}).build();
        when(beastModeRunRepository.findByIdForUpdate(run.getId())).thenReturn(Optional.of(run));
        when(imports.findByIdAndUserId(importId, userId)).thenReturn(Optional.of(
                com.jobos.discovery.entity.DiscoveryRun.builder().status(com.jobos.discovery.entity.DiscoveryRun.Status.FAILED)
                        .error("Fixture provider timeout").build()));
        orchestrator.resumeAfterDiscovery(userId, run.getId());
        assertEquals(BeastModeRun.Status.FAILED, run.getStatus());
        assertEquals("Fixture provider timeout", run.getErrors().get(0).get("error").asText());
        verifyNoInteractions(outboxRepository);
    }

    @Test
    void queuesNothingWhenNoCandidatesMeetThreshold() {
        UUID userId = UUID.randomUUID();
        User user = User.builder().id(userId).email("a@b.com").fullName("A").beastModeConfig(new ObjectMapper().createObjectNode()).build();
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(jobMatchRepository
                .findEligibleBeastModeCandidates(
                        any(), any(), anyInt()))
                .thenReturn(List.of());

        BeastModeRun run = orchestrator.triggerRun(userId, new com.jobos.beastmode.dto.BeastModeConfig(86, 7), List.of(), List.of());

        verify(jobMatchRepository).findEligibleBeastModeCandidates(userId, JobMatch.Status.NEW, 86);
        assertEquals(7, run.getConfigSnapshot().get("maxApplicationsPerDay").asInt());
        assertEquals(0, run.getJobsScanned());
        assertEquals(0, run.getJobsQueuedForTailoring());
        verify(outboxRepository, never()).save(any());
    }
    @Test
    void expiredProcessingIsQuarantinedWithoutPublishingAnotherExternalTask() {
        UUID user = UUID.randomUUID();
        JobMatch stale = match(user, 90);
        stale.setBeastModeRunId(UUID.randomUUID());
        stale.setStatus(JobMatch.Status.PROCESSING);
        when(jobMatchRepository.findByStatusAndBeastModeProcessingStartedAtBefore(eq(JobMatch.Status.PROCESSING), any())).thenReturn(List.of(stale));
        when(jobMatchRepository.quarantineStaleProcessing(eq(stale.getId()), any())).thenReturn(1);
        orchestrator.recoverStaleProcessing();
        verify(jobMatchRepository).quarantineStaleProcessing(eq(stale.getId()), any());
        verify(outboxRepository, never()).save(any());
    }
    @Test
    void expiredPreSideEffectWorkIsRequeuedThroughDurableOutbox() {
        JobMatch stale = match(UUID.randomUUID(), 90);
        stale.setBeastModeRunId(UUID.randomUUID());
        stale.setStatus(JobMatch.Status.PROCESSING);
        when(jobMatchRepository.findByStatusAndBeastModeProcessingStartedAtBefore(eq(JobMatch.Status.PROCESSING), any())).thenReturn(List.of(stale));
        when(jobMatchRepository.recoverPreSideEffectClaim(eq(stale.getId()), any())).thenReturn(1);
        orchestrator.recoverStaleProcessing();
        verify(outboxRepository).save(argThat(event -> event.getPayload().contains(stale.getJobId().toString())));
        verify(jobMatchRepository, never()).quarantineStaleProcessing(any(), any());
    }
}
