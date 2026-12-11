package com.jobos.discovery.normalize;

import com.jobos.jobs.entity.Job;

import java.time.Instant;

/** One scraped item, mapped and cleaned. Everything here is plain text; applyUrl is canonical and safe to store. */
public record NormalizedJob(
        String sourceJobId,
        String title,
        String company,
        String location,
        String description,
        String applyUrl,
        Instant postedAt,
        Job.RemoteType remoteType,
        String salaryText
) {
}
