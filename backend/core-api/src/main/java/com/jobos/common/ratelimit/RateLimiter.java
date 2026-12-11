package com.jobos.common.ratelimit;

import java.time.Duration;

/** A fixed-window attempt counter. */
public interface RateLimiter {

    /**
     * Counts one attempt against {@code key}.
     *
     * @return true if this attempt is still within {@code maxAttempts} for the current window,
     *         false once the limit has been exceeded
     */
    boolean tryAcquire(String key, int maxAttempts, Duration window);
}
