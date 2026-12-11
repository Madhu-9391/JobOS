package com.jobos.discovery.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.discovery.entity.DiscoverySource;

import java.time.Instant;
import java.util.UUID;

public record SourceResponse(
        UUID id,
        String label,
        DiscoverySource.Portal portal,
        String actorId,
        JsonNode input,
        JsonNode fieldMapping,
        int maxItems,
        int intervalMinutes,
        boolean enabled,
        Instant acknowledgedAt,
        Instant previewedAt,
        Instant lastRunAt,
        String lastRunStatus,
        Instant createdAt
) {
}
