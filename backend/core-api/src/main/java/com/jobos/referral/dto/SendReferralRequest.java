package com.jobos.referral.dto;

import jakarta.validation.constraints.NotBlank;

public record SendReferralRequest(
        @NotBlank String subject,
        @NotBlank String body
) {
}
