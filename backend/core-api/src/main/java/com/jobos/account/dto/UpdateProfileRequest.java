package com.jobos.account.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

public record UpdateProfileRequest(
        @Size(max = 50) String phone,
        @Size(max = 500) String linkedinUrl,
        @Size(max = 500) String githubUrl,
        @Size(max = 500) String portfolioUrl,
        @Size(max = 255) String workAuthorization,
        @Min(0) Integer noticePeriodDays
) {
}
