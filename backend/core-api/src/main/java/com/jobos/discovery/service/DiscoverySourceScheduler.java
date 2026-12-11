package com.jobos.discovery.service;

import com.jobos.discovery.repository.DiscoverySourceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.time.Instant;

@Component
@RequiredArgsConstructor
@Slf4j
public class DiscoverySourceScheduler {
    private final DiscoverySourceRepository sources;
    private final DiscoveryExecutionService execution;

    @Scheduled(fixedDelayString = "${jobos.discovery.scheduler-interval-ms:600000}", initialDelay = 90000)
    public void runDueSources() {
        for (var source : sources.findByEnabledTrue()) {
            try {
                execution.requestDueImport(source.getUserId(), source.getId(), Instant.now());
            } catch (RuntimeException failure) {
                log.warn("Could not schedule discovery source {}", source.getId(), failure);
            }
        }
    }
}
