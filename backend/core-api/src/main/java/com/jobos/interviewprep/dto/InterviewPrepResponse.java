package com.jobos.interviewprep.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

public record InterviewPrepResponse(
        UUID id,
        String status,
        JsonNode questions,
        String error,
        Instant createdAt,
        Instant completedAt
) {
}
