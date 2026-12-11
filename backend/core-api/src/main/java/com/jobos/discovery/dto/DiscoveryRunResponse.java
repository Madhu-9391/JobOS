package com.jobos.discovery.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.discovery.entity.DiscoveryRun;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record DiscoveryRunResponse(
        UUID id,
        UUID sourceId,
        String status,
        boolean preview,
        int itemsFetched,
        int itemsValid,
        int itemsSkipped,
        int jobsCreated,
        int jobsDuplicate,
        String scoringStatus,
        int scoredJobs,
        String scoringError,
        JsonNode skipReasons,
        JsonNode duplicateReasons,
        JsonNode fieldMappingSuggestions,
        JsonNode previewItems,
        BigDecimal costUsd,
        String error,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt
) {
    public static DiscoveryRunResponse from(DiscoveryRun run) {
        return new DiscoveryRunResponse(run.getId(), run.getSourceId(), run.getStatus().name(), run.isPreview(),
                run.getItemsFetched(), run.getItemsValid(), run.getItemsSkipped(), run.getJobsCreated(), run.getJobsDuplicate(),
                run.getScoringStatus().name(), run.getScoredJobs(), run.getScoringError(), run.getSkipReasons(), run.getDuplicateReasons(), run.getFieldMappingSuggestions(), run.getPreviewItems(),
                run.getCostUsd(), run.getError(), run.getCreatedAt(), run.getStartedAt(), run.getFinishedAt());
    }
}
