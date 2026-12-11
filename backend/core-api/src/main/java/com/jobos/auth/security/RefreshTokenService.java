package com.jobos.auth.security;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

/**
 * Refresh tokens are opaque, cryptographically random strings — never JWTs.
 * We store only a SHA-256 hash of the token in Redis (key -> userId), keyed by the hash,
 * so a leaked Redis dump doesn't hand out usable tokens. TTL on the Redis key handles
 * expiry; explicit deletion handles revocation (logout, password change, "log out everywhere").
 */
@Service
@RequiredArgsConstructor
public class RefreshTokenService {

    private static final String KEY_PREFIX = "refresh_token:";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final StringRedisTemplate redisTemplate;

    @Value("${jobos.jwt.refresh-token-ttl-days}")
    private long refreshTokenTtlDays;

    private static final String USER_TOKENS_SET_PREFIX = "refresh_tokens_by_user:";
    private static final DefaultRedisScript<String> CONSUME_SCRIPT = new DefaultRedisScript<>(
            "local value = redis.call('GET', KEYS[1]); " +
            "if not value then return nil end; " +
            "redis.call('DEL', KEYS[1]); " +
            "redis.call('SREM', KEYS[2] .. value, ARGV[1]); " +
            "return value", String.class);

    public String issue(UUID userId) {
        String rawToken = generateRawToken();
        String hashed = sha256(rawToken);
        String tokenKey = KEY_PREFIX + hashed;
        Duration ttl = Duration.ofDays(refreshTokenTtlDays);

        redisTemplate.opsForValue().set(tokenKey, userId.toString(), ttl);
        // Track this token hash against the user so "log out everywhere" can find and
        // delete every outstanding refresh token for them, not just the current one.
        String userSetKey = USER_TOKENS_SET_PREFIX + userId;
        redisTemplate.opsForSet().add(userSetKey, hashed);
        redisTemplate.expire(userSetKey, ttl);
        return rawToken;
    }

    public Optional<UUID> validateAndConsume(String rawToken) {
        String hashed = sha256(rawToken);
        String key = KEY_PREFIX + hashed;
        // GET + DEL + SREM execute in one Redis Lua transaction. The owner set key is
        // derived from the stored UUID, so the token and logout-everywhere index stay aligned.
        String userId = redisTemplate.execute(CONSUME_SCRIPT,
                java.util.List.of(key, USER_TOKENS_SET_PREFIX), hashed);
        return userId == null ? Optional.empty() : Optional.of(UUID.fromString(userId));
    }

    /** "Log out everywhere" — revokes every outstanding refresh token for this user. */
    public void revokeAllForUser(UUID userId) {
        String userSetKey = USER_TOKENS_SET_PREFIX + userId;
        var hashes = redisTemplate.opsForSet().members(userSetKey);
        if (hashes != null) {
            hashes.forEach(hash -> redisTemplate.delete(KEY_PREFIX + hash));
        }
        redisTemplate.delete(userSetKey);
    }

    private String generateRawToken() {
        byte[] bytes = new byte[64];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes());
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
