package com.jobos.beastmode.service;

import com.jobos.beastmode.entity.BeastModeRun;
import com.jobos.beastmode.dto.BeastModeConfig;
import com.jobos.common.exception.AuthException;
import com.jobos.jobs.service.JobIngestionService;
import com.jobos.jobs.service.JobMatchingService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import com.jobos.discovery.repository.DiscoverySourceRepository;
import com.jobos.discovery.service.DiscoveryExecutionService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class BeastModeStartService {
    private final JobIngestionService ingestion;
    private final JobMatchingService matching;
    private final BeastModeOrchestrator orchestrator;

    private final DiscoverySourceRepository sources;
    private final DiscoveryExecutionService discovery;

    public BeastModeRun start(UUID userId, BeastModeConfig runConfig) {
        if (!matching.hasActiveMasterResume(userId)) {
            throw new AuthException("NO_MASTER_RESUME", "Upload a master resume before starting Beast Mode.");
        }
        ingestion.ingestAll();
        return startAfterIngestion(userId, runConfig);
    }

    BeastModeRun startAfterIngestion(UUID userId, BeastModeConfig runConfig) {
        matching.scoreNewJobsForUser(userId);
        var imports = new ArrayList<UUID>();
        var failedSources = new ArrayList<UUID>();
        Instant now = Instant.now();
        for (UUID sourceId : sources.findEnabledIds(userId)) {
            try {
                // Each source commits independently before the coordinator locks the user.
                discovery.requestDueImport(userId, sourceId, now).ifPresent(imports::add);
            } catch (RuntimeException failure) {
                failedSources.add(sourceId);
                log.warn("Could not start discovery source {} ({})", sourceId, failure.getClass().getSimpleName());
            }
        }
        return orchestrator.triggerRun(userId, runConfig, imports, failedSources);
    }
}
