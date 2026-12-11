package com.jobos.application.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "applications")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Application {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "job_id", nullable = false)
    private UUID jobId;

    @Column(name = "resume_id")
    private UUID resumeId;

    @Column(name = "cover_letter_id")
    private UUID coverLetterId;

    @Column(name = "beast_mode_run_id")
    private UUID beastModeRunId;

    @Column(name = "auto_submission_attempted_at")
    private Instant autoSubmissionAttemptedAt;

    @Enumerated(EnumType.STRING)
    @Builder.Default
    @Column(nullable = false)
    private Stage stage = Stage.APPLIED;

    @Column(name = "salary_offered")
    private BigDecimal salaryOffered;

    @Column(columnDefinition = "text")
    private String notes;

    @Column(name = "followup_email", length = 320)
    private String followupEmail;

    @Column(name = "applied_at")
    private Instant appliedAt;

    @Column(name = "last_activity_at", nullable = false)
    private Instant lastActivityAt;

    public enum Stage {
        PREPARED, APPLIED, OA, ASSIGNMENT, HR_ROUND, TECHNICAL, MANAGER_ROUND, OFFER, REJECTED, GHOSTED
    }
}
