package com.jobos.application.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record SendFollowUpRequest(
        @NotBlank @Email String toEmail,
        @NotBlank String subject,
        @NotBlank String body
) {
}
