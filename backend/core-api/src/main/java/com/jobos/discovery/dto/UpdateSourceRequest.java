package com.jobos.discovery.dto;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.Size;

/** Every field is optional; null leaves it unchanged. An empty object for fieldMapping clears it. */
public record UpdateSourceRequest(
        @Size(max = 100) String label,
        @Size(max = 200) String actorId,
        JsonNode input,
        JsonNode fieldMapping,
        Integer maxItems,
        Integer intervalMinutes,
        Boolean enabled,
        Boolean acknowledged
) {
}
