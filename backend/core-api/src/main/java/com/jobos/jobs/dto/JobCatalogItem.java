package com.jobos.jobs.dto;

import com.jobos.jobs.entity.Job;
import com.jobos.jobs.entity.JobMatch;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record JobCatalogItem(
        UUID jobId,
        UUID matchId,
        String title,
        String company,
        String location,
        String remoteType,
        BigDecimal salaryMin,
        BigDecimal salaryMax,
        String applyUrl,
        Integer atsScore,
        Integer keywordScore,
        Integer semanticScore,
        Integer fitScore,
        Integer contextualScore,
        String contextualRationale,
        Double resumeMatchPct,
        List<String> matchedSkills,
        List<String> missingSkills,
        String priority,
        String status,
        boolean saved,
        boolean scored,
        Instant scrapedAt
) {
    public static JobCatalogItem from(Job job, JobMatch match, boolean saved) {
        return new JobCatalogItem(
                job.getId(),
                match == null ? null : match.getId(),
                job.getTitle(),
                job.getCompany(),
                job.getLocation(),
                job.getRemoteType() == null ? null : job.getRemoteType().name(),
                job.getSalaryMin(),
                job.getSalaryMax(),
                job.getApplyUrl(),
                match == null ? null : match.getAtsScore(),
                match == null ? null : match.getKeywordScore(),
                match == null ? null : match.getSemanticScore(),
                match == null ? null : match.getFitScore(),
                match == null ? null : match.getContextualScore(),
                match == null ? null : match.getContextualRationale(),
                match == null || match.getResumeMatchPct() == null ? null : match.getResumeMatchPct().doubleValue(),
                match == null || match.getMatchedSkills() == null ? List.of() : match.getMatchedSkills(),
                match == null || match.getMissingSkills() == null ? List.of() : match.getMissingSkills(),
                match == null || match.getPriority() == null ? null : match.getPriority().name(),
                saved ? "BOOKMARKED" : match == null || match.getStatus() == null ? "NEW" : match.getStatus().name(),
                saved,
                match != null,
                job.getScrapedAt()
        );
    }
}
