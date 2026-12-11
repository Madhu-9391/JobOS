package com.jobos.discovery.dto;

import com.fasterxml.jackson.databind.JsonNode;

/** Safe subset of Apify Actor metadata; never returns credentials or deployment keys. */
public record ApifyActorInspectionResponse(
        String actorId,
        String title,
        String description,
        boolean deprecated,
        String buildNumber,
        JsonNode inputSchema,
        JsonNode exampleInput,
        boolean schemaAvailable
) { }
