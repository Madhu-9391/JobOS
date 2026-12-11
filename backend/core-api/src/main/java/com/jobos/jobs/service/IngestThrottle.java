package com.jobos.jobs.service;

import com.jobos.common.exception.AuthException;
import com.jobos.common.ratelimit.RateLimiter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/**
 * Limits how often one user can trigger a job search by hand. Ingestion is global and slow - it
 * calls every configured job board - and it also runs on a schedule, so an unthrottled button (or
 * a script hammering the endpoint) would only multiply requests to those external services.
 */
@Component
@RequiredArgsConstructor
public class IngestThrottle {

    public static final int MAX_PER_WINDOW = 5;
    public static final Duration WINDOW = Duration.ofHours(1);

    private final RateLimiter rateLimiter;

    public void checkAllowed(UUID userId) {
        if (!rateLimiter.tryAcquire("job_ingest:" + userId, MAX_PER_WINDOW, WINDOW)) {
            throw new AuthException("TOO_MANY_ATTEMPTS",
                    "You've searched for new jobs several times in the last hour. New postings are also picked up "
                            + "automatically on a schedule, so please try again a little later.");
        }
    }
}
