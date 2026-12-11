package com.jobos.referral.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record AddContactRequest(
        @NotBlank @Size(max = 255) String company,
        @NotBlank @Size(max = 255) String name,
        @Size(max = 255) String role,
        @Email @Size(max = 255) String email,   // optional — a contact can exist without a known email yet
        @Size(max = 500) String linkedinUrl
) {
}
