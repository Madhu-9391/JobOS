package com.jobos.discovery.entity;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/** One place to look for jobs: an Apify actor (chosen by the user) plus its input, run on the user's own Apify account. */
@Entity
@Table(name = "discovery_sources")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DiscoverySource {

    /** Portals whose terms prohibit automated collection need an explicit, stored acknowledgement. */
    public enum Portal {
        LINKEDIN(true), NAUKRI(true), WELLFOUND(true), INSTAHYRE(true), OTHER(false);

        private final boolean needsAcknowledgement;

        Portal(boolean needsAcknowledgement) {
            this.needsAcknowledgement = needsAcknowledgement;
        }

        public boolean needsAcknowledgement() {
            return needsAcknowledgement;
        }
    }

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(nullable = false, length = 100)
    private String label;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Portal portal;

    @Column(name = "actor_id", nullable = false, length = 200)
    private String actorId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "input_json", columnDefinition = "jsonb")
    private JsonNode inputJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "field_mapping", columnDefinition = "jsonb")
    private JsonNode fieldMapping;

    @Column(name = "max_items", nullable = false)
    private int maxItems;

    @Column(name = "interval_minutes", nullable = false)
    private int intervalMinutes;

    @Column(nullable = false)
    private boolean enabled;

    @Column(name = "acknowledged_at")
    private Instant acknowledgedAt;

    /** Set when a small preview run succeeded and its items mapped to usable jobs. */
    @Column(name = "previewed_at")
    private Instant previewedAt;

    @Column(name = "last_run_at")
    private Instant lastRunAt;

    @Column(name = "last_run_status", length = 20)
    private String lastRunStatus;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
