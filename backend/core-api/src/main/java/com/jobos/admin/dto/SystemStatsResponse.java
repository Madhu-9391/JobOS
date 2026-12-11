package com.jobos.admin.dto;

public record SystemStatsResponse(
        long totalUsers,
        long activeUsers,
        long disabledUsers,
        long beastModeEnabledUsers,
        long totalJobsIngested,
        long totalApplications,
        long totalResumesTailored,
        long totalReferralsSent,
        long totalCoverLettersGenerated,
        long totalBeastModeRuns
) {
}
