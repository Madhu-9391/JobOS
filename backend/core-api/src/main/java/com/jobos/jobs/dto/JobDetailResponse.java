package com.jobos.jobs.dto;

import com.jobos.jobs.entity.Job;

import java.time.Instant;
import java.util.UUID;

public record JobDetailResponse(
        UUID jobId,
        String title,
        String company,
        String location,
        String remoteType,
        String description,
        String applyUrl,
        String source,
        Instant scrapedAt
) {
    public static JobDetailResponse from(Job job) {
        return new JobDetailResponse(
                job.getId(),
                job.getTitle(),
                job.getCompany(),
                job.getLocation(),
                job.getRemoteType() == null ? null : job.getRemoteType().name(),
                job.getDescription(),
                job.getApplyUrl(),
                job.getSource(),
                job.getScrapedAt()
        );
    }
}
