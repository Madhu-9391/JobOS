package com.jobos.copilot.service;

import com.jobos.copilot.repository.ApplicationCopilotSessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Component
@RequiredArgsConstructor
@Slf4j
public class CopilotSessionCleanupService {
    private static final List<String> TERMINAL = List.of("SUBMITTED", "FAILED", "DISCARDED", "EXPIRED");
    private final ApplicationCopilotSessionRepository repository;

    @Scheduled(cron = "0 20 3 * * *")
    @Transactional
    public void purgeOldTerminalSessions() {
        long removed = repository.deleteByExpiresAtBeforeAndStatusIn(Instant.now().minus(30, ChronoUnit.DAYS), TERMINAL);
        if (removed > 0) log.info("Purged {} old Application Copilot session records", removed);
    }
}
