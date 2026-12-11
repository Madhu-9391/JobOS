package com.jobos.beastmode.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.UUID;

public record BeastModeRunResponse(
        UUID id,
        String status,
        int jobsScanned,
        int jobsQueuedForTailoring,
        int applicationsCreated,
        int applicationsSubmitted,
        int referralsDrafted,
        Instant startedAt,
        Instant finishedAt,
        JsonNode errors
) {
}
