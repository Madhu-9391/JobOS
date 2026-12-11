package com.jobos.referral.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record ContactResponse(
        UUID id,
        String company,
        String name,
        String role,
        String email,
        String linkedinUrl,
        String source,
        BigDecimal confidenceScore,
        Instant createdAt,
        boolean emailVerified,
        String sourceUrl
) {
}
