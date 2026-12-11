package com.jobos.application.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

public record ApplicationEventResponse(
        UUID id,
        String eventType,
        String actor,
        JsonNode payload,
        Instant createdAt
) {
}
