package com.jobos.account.dto;

public record ProfileResponse(
        String phone,
        String linkedinUrl,
        String githubUrl,
        String portfolioUrl,
        String workAuthorization,
        Integer noticePeriodDays
) {
}
