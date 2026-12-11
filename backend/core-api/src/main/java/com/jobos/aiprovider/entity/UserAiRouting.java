package com.jobos.aiprovider.entity;

import com.jobos.common.ai.AiTaskType;
import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

/**
 * An optional per-task override: the provider this user wants tried FIRST for one task. With no
 * row (or a null providerId) the hub builds the best-available chain automatically; the rest of
 * the chain still applies behind the pinned provider. There is never a row for
 * AiTaskType.EMBEDDING - it is pinned, and the table's CHECK constraint rejects it.
 */
@Entity
@Table(name = "user_ai_routing")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserAiRouting {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AiTaskType task;

    @Column(name = "provider_id")
    private UUID providerId;

    @Column(name = "local_only", nullable = false)
    private boolean localOnly;

    @Column(name = "model_id", length = 100)
    private String modelId;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
