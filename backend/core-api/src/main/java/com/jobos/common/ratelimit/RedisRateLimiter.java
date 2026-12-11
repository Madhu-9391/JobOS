package com.jobos.common.ratelimit;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * The same INCR-then-EXPIRE counter the password-reset limiter uses, as a reusable component,
 * with one hardening: if a counter ever has no expiry (the process died between INCR and EXPIRE)
 * it is given one, rather than blocking that key forever.
 */
@Component
@RequiredArgsConstructor
public class RedisRateLimiter implements RateLimiter {

    private static final String PREFIX = "rate_limit:";

    private final StringRedisTemplate redis;

    @Override
    public boolean tryAcquire(String key, int maxAttempts, Duration window) {
        String redisKey = PREFIX + key;
        Long count = redis.opsForValue().increment(redisKey);
        boolean firstHit = count != null && count == 1;
        if (firstHit) {
            redis.expire(redisKey, window);
        } else {
            Long ttl = redis.getExpire(redisKey);
            if (ttl != null && ttl < 0) {
                redis.expire(redisKey, window);
            }
        }
        return count == null || count <= maxAttempts;
    }
}
