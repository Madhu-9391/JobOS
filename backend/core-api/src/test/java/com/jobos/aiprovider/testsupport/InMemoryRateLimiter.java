package com.jobos.aiprovider.testsupport;

import com.jobos.common.ratelimit.RateLimiter;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/** Counts attempts per key and never lets the window lapse - enough to test "limited after N". */
public final class InMemoryRateLimiter implements RateLimiter {

    private final Map<String, Integer> counts = new HashMap<>();

    @Override
    public boolean tryAcquire(String key, int maxAttempts, Duration window) {
        int count = counts.merge(key, 1, Integer::sum);
        return count <= maxAttempts;
    }
}
