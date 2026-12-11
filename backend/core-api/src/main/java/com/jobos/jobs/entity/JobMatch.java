package com.jobos.jobs.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Entity
@org.hibernate.annotations.DynamicUpdate
@Table(name = "job_matches")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class JobMatch {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "job_id", nullable = false)
    private UUID jobId;

    @Column(name = "ats_score", nullable = false)
    private int atsScore;

    @Column(name = "keyword_score", nullable = false)
    private int keywordScore;

    @Column(name = "semantic_score", nullable = false)
    private int semanticScore;

    @Column(name = "fit_score", nullable = false)
    private int fitScore;

    @Column(name = "contextual_score")
    private Integer contextualScore;

    @Column(name = "contextual_rationale", columnDefinition = "text")
    private String contextualRationale;

    @Column(name = "resume_match_pct", nullable = false)
    private BigDecimal resumeMatchPct;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "matched_skills", columnDefinition = "text[]")
    private List<String> matchedSkills;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "missing_skills", columnDefinition = "text[]")
    private List<String> missingSkills;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Priority priority;

    @Enumerated(EnumType.STRING)
    @Builder.Default
    @Column(nullable = false)
    private Status status = Status.NEW;

    @Column(name = "computed_at", nullable = false)
    private Instant computedAt;

    @Column(name = "beast_mode_run_id")
    private UUID beastModeRunId;

    @Column(name = "beast_mode_processing_started_at")
    private Instant beastModeProcessingStartedAt;

    @Builder.Default
    @Column(name = "beast_mode_processing_attempts", nullable = false)
    private int beastModeProcessingAttempts = 0;

    public enum Priority { GREEN, YELLOW, RED }

    public enum Status { NEW, PROCESSING, BOOKMARKED, HIDDEN, PREPARED, MANUAL_REVIEW, APPLIED }
}
