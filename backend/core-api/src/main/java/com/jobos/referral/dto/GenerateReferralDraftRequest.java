package com.jobos.referral.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record GenerateReferralDraftRequest(
        @NotNull UUID contactId,
        @NotNull UUID jobId,
        UUID applicationId // optional - links the referral to a tracked application if one exists
) {
}
