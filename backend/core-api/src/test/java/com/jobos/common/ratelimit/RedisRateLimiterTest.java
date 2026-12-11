package com.jobos.common.ratelimit;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RedisRateLimiterTest {

    /** Just enough Redis: INCR, EXPIRE and TTL, with the TTL reported as -1 when none was set. */
    static class FakeRedis extends StringRedisTemplate {
        final Map<String, Long> counters = new HashMap<>();
        final Map<String, Duration> expiries = new HashMap<>();

        @Override
        @SuppressWarnings("unchecked")
        public ValueOperations<String, String> opsForValue() {
            return (ValueOperations<String, String>) Proxy.newProxyInstance(
                    ValueOperations.class.getClassLoader(), new Class<?>[]{ValueOperations.class}, (p, m, a) -> {
                        if (m.getName().equals("increment") && a.length == 1) {
                            return counters.merge((String) a[0], 1L, Long::sum);
                        }
                        throw new UnsupportedOperationException(m.getName());
                    });
        }

        @Override
        public Boolean expire(String key, Duration timeout) {
            expiries.put(key, timeout);
            return true;
        }

        @Override
        public Long getExpire(String key) {
            return expiries.containsKey(key) ? expiries.get(key).toSeconds() : -1L;
        }
    }

    private final FakeRedis redis = new FakeRedis();
    private final RedisRateLimiter limiter = new RedisRateLimiter(redis);
    private static final Duration HOUR = Duration.ofHours(1);

    @Test
    void allowsAttemptsUpToTheLimitThenBlocks() {
        assertTrue(limiter.tryAcquire("k", 3, HOUR));
        assertTrue(limiter.tryAcquire("k", 3, HOUR));
        assertTrue(limiter.tryAcquire("k", 3, HOUR));
        assertFalse(limiter.tryAcquire("k", 3, HOUR));
        assertFalse(limiter.tryAcquire("k", 3, HOUR));
    }

    @Test
    void theFirstAttemptStartsTheWindow() {
        limiter.tryAcquire("k", 3, HOUR);
        assertEquals(HOUR, redis.expiries.get("rate_limit:k"));
    }

    @Test
    void laterAttemptsDoNotRestartTheWindow() {
        limiter.tryAcquire("k", 3, HOUR);
        redis.expiries.put("rate_limit:k", Duration.ofMinutes(5));   // some time has passed

        limiter.tryAcquire("k", 3, HOUR);

        assertEquals(Duration.ofMinutes(5), redis.expiries.get("rate_limit:k"));
    }

    @Test
    void differentKeysAreCountedSeparately() {
        assertTrue(limiter.tryAcquire("a", 1, HOUR));
        assertFalse(limiter.tryAcquire("a", 1, HOUR));
        assertTrue(limiter.tryAcquire("b", 1, HOUR));
    }

    @Test
    void aCounterThatLostItsExpiryIsGivenOneInsteadOfBlockingTheKeyForever() {
        redis.counters.put("rate_limit:k", 5L);   // e.g. the process died between INCR and EXPIRE

        limiter.tryAcquire("k", 3, HOUR);

        assertEquals(HOUR, redis.expiries.get("rate_limit:k"));
    }
}
