package com.jobos.application.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record ApplicationResponse(
        UUID id,
        UUID jobId,
        String jobTitle,
        String company,
        UUID resumeId,
        String stage,
        BigDecimal salaryOffered,
        String notes,
        Instant appliedAt,
        Instant lastActivityAt,
        String followupEmail
) {
}
