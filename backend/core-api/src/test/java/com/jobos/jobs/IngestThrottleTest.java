package com.jobos.jobs;

import com.jobos.aiprovider.testsupport.InMemoryRateLimiter;
import com.jobos.common.exception.AuthException;
import com.jobos.jobs.service.IngestThrottle;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class IngestThrottleTest {

    private final IngestThrottle throttle = new IngestThrottle(new InMemoryRateLimiter());

    @Test
    void allowsTheFirstFewSearchesThenRefusesWith429() {
        UUID user = UUID.randomUUID();
        for (int i = 0; i < IngestThrottle.MAX_PER_WINDOW; i++) {
            throttle.checkAllowed(user);
        }

        AuthException blocked = assertThrows(AuthException.class, () -> throttle.checkAllowed(user));

        assertEquals("TOO_MANY_ATTEMPTS", blocked.getErrorCode());
        assertTrue(blocked.getMessage().contains("automatically"));   // tells the user what to do instead
    }

    @Test
    void theLimitIsPerUserSoOneUserCannotLockOutAnother() {
        UUID busy = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        for (int i = 0; i < IngestThrottle.MAX_PER_WINDOW; i++) {
            throttle.checkAllowed(busy);
        }

        assertThrows(AuthException.class, () -> throttle.checkAllowed(busy));
        throttle.checkAllowed(other);   // unaffected
    }
}
