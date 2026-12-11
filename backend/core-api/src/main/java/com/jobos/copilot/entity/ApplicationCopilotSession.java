package com.jobos.copilot.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/** Durable ownership and lifecycle metadata for a short-lived Playwright session. */
@Entity
@Table(name = "application_copilot_sessions")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ApplicationCopilotSession {

    private static final Set<String> TERMINAL_STATUSES = Set.of("SUBMITTED", "FAILED", "DISCARDED", "EXPIRED");

    @Id
    @Column(name = "session_id", nullable = false, length = 64)
    private String sessionId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "job_id")
    private UUID jobId;

    @Column(name = "session_type", nullable = false, length = 32)
    @Builder.Default
    private String sessionType = "APPLICATION";

    @Column(name = "resume_id", nullable = false)
    private UUID resumeId;

    @Column(nullable = false, length = 40)
    private String status;

    @Column(length = 40)
    private String platform;

    @Column(name = "application_url", length = 2048)
    private String applicationUrl;

    @Column(name = "status_message", length = 1000)
    private String statusMessage;

    @Column(name = "pages_visited")
    private Integer pagesVisited;

    @Column(name = "auto_submit_attempted")
    private Boolean autoSubmitAttempted;

    @Column(name = "auto_submit_enabled", nullable = false)
    @Builder.Default
    private boolean autoSubmitEnabled = false;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Version
    @Column(nullable = false)
    private long version;

    public boolean isTerminal() { return TERMINAL_STATUSES.contains(status); }
    public boolean isExpiredAt(Instant now) { return expiresAt != null && !expiresAt.isAfter(now); }
}
