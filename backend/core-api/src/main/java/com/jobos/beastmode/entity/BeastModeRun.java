package com.jobos.beastmode.entity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "beast_mode_runs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BeastModeRun {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Builder.Default
    @Column(nullable = false)
    private Status status = Status.RUNNING;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "config_snapshot", columnDefinition = "jsonb")
    private JsonNode configSnapshot;

    @Column(name = "jobs_scanned", nullable = false)
    @Builder.Default
    private int jobsScanned = 0;

    @Column(name = "jobs_queued_for_tailoring", nullable = false)
    @Builder.Default
    private int jobsQueuedForTailoring = 0;

    @Column(name = "applications_created", nullable = false)
    @Builder.Default
    private int applicationsCreated = 0;

    @Column(name = "applications_submitted", nullable = false)
    @Builder.Default
    private int applicationsSubmitted = 0;

    @Column(name = "referrals_drafted", nullable = false)
    @Builder.Default
    private int referralsDrafted = 0;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false)
    @Builder.Default
    private JsonNode errors = JsonNodeFactory.instance.arrayNode();

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "discovery_run_ids", nullable = false, columnDefinition = "uuid[]")
    @Builder.Default
    private UUID[] discoveryRunIds = new UUID[0];

    @Column(name = "queued_at")
    private Instant queuedAt;

    public enum Status {
        DISCOVERING, RUNNING, COMPLETED, PARTIALLY_COMPLETED, FAILED
    }
}
