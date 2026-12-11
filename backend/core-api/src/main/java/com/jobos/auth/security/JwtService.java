package com.jobos.auth.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

/**
 * Issues and validates short-lived JWT access tokens.
 * Refresh tokens are NOT JWTs — they're opaque random strings stored (hashed) in Redis,
 * so they can be individually revoked (see RefreshTokenService). This is deliberate:
 * a stateless JWT refresh token can't be revoked before it expires; an opaque token can.
 */
@Service
public class JwtService {

    private final SecretKey signingKey;
    private final JwtParser parser;
    private final long accessTokenTtlMinutes;

    private static final String PLACEHOLDER_SECRET = "change_this_to_a_long_random_string_in_prod";

    public JwtService(
            @Value("${jobos.jwt.secret}") String secret,
            @Value("${jobos.jwt.access-token-ttl-minutes}") long accessTokenTtlMinutes
    ) {
        // The placeholder in application.yml's default is deliberately 44 characters - long
        // enough to pass the >=32-byte check below on its own, which means the length check
        // alone would silently let someone deploy with the literal checked-in placeholder
        // still in place. Checking for the exact placeholder value closes that gap regardless
        // of environment/profile - there's no legitimate reason this literal string would ever
        // be the real secret.
        if (PLACEHOLDER_SECRET.equals(secret) || "jobos-local-jwt-secret-change-before-production-123456".equals(secret)) {
            throw new IllegalStateException(
                    "jobos.jwt.secret is still set to the default placeholder value. "
                            + "Set a real random JWT_SECRET in your .env before running this anywhere "
                            + "other than a throwaway local instance.");
        }

        // HS256 requires a key of at least 256 bits (32 bytes). Pad/hash if the configured
        // secret is shorter, so local dev with a short placeholder secret doesn't blow up.
        byte[] keyBytes = secret.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < 32) {
            throw new IllegalStateException(
                    "jobos.jwt.secret must be at least 32 characters. Set JWT_SECRET in your .env.");
        }
        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
        this.parser = Jwts.parser().verifyWith(signingKey).build();
        this.accessTokenTtlMinutes = accessTokenTtlMinutes;
    }

    public String generateAccessToken(UUID userId, String email, String role) {
        Instant now = Instant.now();
        Instant expiry = now.plus(accessTokenTtlMinutes, ChronoUnit.MINUTES);

        return Jwts.builder()
                .subject(userId.toString())
                .claims(Map.of("email", email, "role", role))
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiry))
                .signWith(signingKey)
                .compact();
    }

    public long getAccessTokenTtlSeconds() {
        return accessTokenTtlMinutes * 60;
    }

    /** @throws io.jsonwebtoken.JwtException if the token is invalid, tampered, or expired */
    public Claims parseAndValidate(String token) {
        return parser.parseSignedClaims(token)
                .getPayload();
    }

    public UUID extractUserId(String token) {
        return UUID.fromString(parseAndValidate(token).getSubject());
    }
}
