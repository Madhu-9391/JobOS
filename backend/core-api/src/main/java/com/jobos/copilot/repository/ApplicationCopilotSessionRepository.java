package com.jobos.copilot.repository;

import com.jobos.copilot.entity.ApplicationCopilotSession;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface ApplicationCopilotSessionRepository extends JpaRepository<ApplicationCopilotSession, String> {
    Optional<ApplicationCopilotSession> findBySessionIdAndUserId(String sessionId, UUID userId);
    Optional<ApplicationCopilotSession> findFirstByUserIdAndJobIdAndStatus(UUID userId, UUID jobId, String status);
    long deleteByExpiresAtBeforeAndStatusIn(Instant cutoff, java.util.List<String> terminalStatuses);
}
