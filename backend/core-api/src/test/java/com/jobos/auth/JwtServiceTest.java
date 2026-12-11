package com.jobos.auth;

import com.jobos.auth.security.JwtService;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class JwtServiceTest {

    private final JwtService jwtService = new JwtService(
            "test_secret_that_is_at_least_32_characters_long",
            15
    );

    @Test
    void generatesTokenThatParsesBackToSameUser() {
        UUID userId = UUID.randomUUID();
        String token = jwtService.generateAccessToken(userId, "test@example.com", "USER");

        assertEquals(userId, jwtService.extractUserId(token));
    }

    @Test
    void rejectsTamperedToken() {
        UUID userId = UUID.randomUUID();
        String token = jwtService.generateAccessToken(userId, "test@example.com", "USER");
        String tampered = token.substring(0, token.length() - 5) + "abcde";

        assertThrows(JwtException.class, () -> jwtService.parseAndValidate(tampered));
    }

    @Test
    void rejectsTokenSignedWithDifferentSecret() {
        JwtService otherService = new JwtService("a_completely_different_secret_of_32_chars_min", 15);
        UUID userId = UUID.randomUUID();
        String token = otherService.generateAccessToken(userId, "test@example.com", "USER");

        assertThrows(JwtException.class, () -> jwtService.parseAndValidate(token));
    }

    @Test
    void rejectsExpiredToken() {
        JwtService shortLived = new JwtService("test_secret_that_is_at_least_32_characters_long", 0);
        UUID userId = UUID.randomUUID();
        String token = shortLived.generateAccessToken(userId, "test@example.com", "USER");

        // TTL of 0 minutes means the token is already expired at parse time.
        assertThrows(ExpiredJwtException.class, () -> shortLived.parseAndValidate(token));
    }

    @Test
    void sharedParserValidatesDistinctTokensConcurrently() throws Exception {
        var executor = java.util.concurrent.Executors.newFixedThreadPool(8);
        try {
            var tasks = new java.util.ArrayList<java.util.concurrent.Callable<Boolean>>();
            for (int i = 0; i < 128; i++) {
                UUID user = UUID.randomUUID();
                String token = jwtService.generateAccessToken(user, "fixture@example.test", "USER");
                tasks.add(() -> user.equals(jwtService.extractUserId(token)));
            }
            for (var result : executor.invokeAll(tasks)) {
                assertTrue(result.get());
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void constructorRejectsSecretShorterThan32Bytes() {
        assertThrows(IllegalStateException.class, () -> new JwtService("too_short", 15));
    }

    @Test
    void constructorRejectsKnownLocalComposeSecret() {
        assertThrows(IllegalStateException.class, () -> new JwtService(
                "jobos-local-jwt-secret-change-before-production-123456", 15));
    }

    @Test
    void constructorRejectsLiteralPlaceholderSecretEvenThoughItsLongEnough() {
        // The placeholder is 44 characters - long enough to pass the length check on its own,
        // which is exactly why it needs its own explicit rejection rather than relying on
        // length alone to catch someone deploying with the checked-in default untouched.
        String placeholder = "change_this_to_a_long_random_string_in_prod";
        assertTrue(placeholder.length() >= 32, "sanity check: placeholder must be long enough to need its own check");
        assertThrows(IllegalStateException.class, () -> new JwtService(placeholder, 15));
    }
}
