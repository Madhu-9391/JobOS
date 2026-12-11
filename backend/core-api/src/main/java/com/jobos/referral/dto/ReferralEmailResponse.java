package com.jobos.referral.dto;

import java.time.Instant;
import java.util.UUID;

public record ReferralEmailResponse(
        UUID id,
        UUID contactId,
        String contactName,
        UUID applicationId,
        String subject,
        String body,
        String status,
        Instant sentAt,
        Instant openedAt
) {
}
