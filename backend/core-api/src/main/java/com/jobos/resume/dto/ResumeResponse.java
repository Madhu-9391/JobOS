package com.jobos.resume.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

public record ResumeResponse(
        UUID id,
        String type,
        int version,
        JsonNode extractedJson,
        Instant createdAt,
        Integer atsScore,
        boolean isActive
) {
}
