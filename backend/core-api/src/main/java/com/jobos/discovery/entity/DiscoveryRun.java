package com.jobos.discovery.entity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One execution of a source: where it got to, what it found, what it cost and why it failed, if it did. */
@Entity
@Table(name = "discovery_runs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DiscoveryRun {

    public enum Status {
        REQUESTED, RUNNING, FETCHING, SUCCEEDED, FAILED, TIMED_OUT, ABORTED;

        public boolean isActive() {
            return this == REQUESTED || this == RUNNING || this == FETCHING;
        }
    }

    /** Import completion and ATS scoring are separate outcomes: an imported job remains available even if scoring fails. */
    public enum ScoringStatus {
        NOT_REQUESTED, PENDING, RUNNING, COMPLETED, SKIPPED_NO_MASTER_RESUME, FAILED
    }

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "source_id", nullable = false)
    private UUID sourceId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(nullable = false)
    private boolean preview;

    @Column(name = "validate_before_import", nullable = false)
    private boolean validateBeforeImport;

    @Column(name = "apify_run_id", length = 64)
    private String apifyRunId;

    @Column(name = "dataset_id", length = 64)
    private String datasetId;

    @Column(name = "items_fetched", nullable = false)
    private int itemsFetched;

    @Column(name = "items_skipped", nullable = false)
    private int itemsSkipped;

    @Column(name = "items_valid", nullable = false)
    private int itemsValid;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "skip_reasons", columnDefinition = "jsonb", nullable = false)
    @Builder.Default
    private JsonNode skipReasons = JsonNodeFactory.instance.objectNode();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "duplicate_reasons", columnDefinition = "jsonb", nullable = false)
    @Builder.Default
    private JsonNode duplicateReasons = JsonNodeFactory.instance.objectNode();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "field_mapping_suggestions", columnDefinition = "jsonb")
    private JsonNode fieldMappingSuggestions;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "preview_items", columnDefinition = "jsonb")
    private JsonNode previewItems;

    @Column(name = "jobs_created", nullable = false)
    private int jobsCreated;

    @Column(name = "jobs_duplicate", nullable = false)
    private int jobsDuplicate;

    @Enumerated(EnumType.STRING)
    @Column(name = "scoring_status", nullable = false, length = 40)
    @Builder.Default
    private ScoringStatus scoringStatus = ScoringStatus.NOT_REQUESTED;

    @Column(name = "scored_jobs", nullable = false)
    private int scoredJobs;

    @Column(name = "scoring_error", length = 500)
    private String scoringError;

    @Column(length = 500)
    private String error;

    @Column(name = "cost_usd")
    private BigDecimal costUsd;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Builder.Default
    @Column(name = "next_action_at", nullable = false)
    private Instant nextActionAt = Instant.now();

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

}
