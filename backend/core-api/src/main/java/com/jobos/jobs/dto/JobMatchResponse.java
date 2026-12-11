package com.jobos.jobs.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record JobMatchResponse(
        UUID matchId,
        UUID jobId,
        String title,
        String company,
        String location,
        String remoteType,
        BigDecimal salaryMin,
        BigDecimal salaryMax,
        String applyUrl,
        int atsScore,
        int keywordScore,
        int semanticScore,
        int fitScore,
        double resumeMatchPct,
        List<String> matchedSkills,
        List<String> missingSkills,
        String priority,
        String status,
        Instant scrapedAt
) {
}
