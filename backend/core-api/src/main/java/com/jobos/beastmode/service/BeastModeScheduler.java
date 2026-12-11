package com.jobos.beastmode.service;

import com.jobos.auth.repository.UserRepository;
import com.jobos.jobs.service.JobIngestionService;
import com.jobos.jobs.service.JobMatchingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class BeastModeScheduler {

    private final UserRepository userRepository;
    private final BeastModeStartService startService;
    private final JobIngestionService ingestion;
    private final JobMatchingService matching;

    private final com.jobos.beastmode.repository.BeastModeRunRepository runs;
    private final BeastModeOrchestrator orchestrator;

    @Scheduled(fixedDelayString = "${jobos.beast-mode.discovery-poll-ms:10000}")
    public void continueDiscoveredRuns() {
        for (var run : runs.findByStatus(com.jobos.beastmode.entity.BeastModeRun.Status.DISCOVERING)) {
            try {
                orchestrator.resumeAfterDiscovery(run.getUserId(), run.getId());
            } catch (RuntimeException failure) {
                log.error("Could not resume Beast Mode run {}", run.getId(), failure);
            }
        }
    }

    @Scheduled(cron = "0 30 8 * * *") // once daily at 8:30am, after job ingestion/scoring have had time to run
    public void runForAllEnabledUsers() {
        var users = userRepository.findAll().stream()
                .filter(u -> u.isBeastModeEnabled() && u.getDeletedAt() == null)
                .filter(u -> matching.hasActiveMasterResume(u.getId()))
                .toList();
        if (users.isEmpty()) return;
        ingestion.ingestAll();
        for (var user : users) {
            try {
                startService.startAfterIngestion(user.getId(), null);
            } catch (Exception e) {
                log.error("Scheduled Beast Mode run failed for user {}: {}", user.getId(), e.getMessage());
            }
        }
    }
}
