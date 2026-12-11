package com.jobos.auth.service;

import com.jobos.auth.entity.PasswordResetToken;
import com.jobos.auth.entity.User;
import com.jobos.auth.repository.PasswordResetTokenRepository;
import com.jobos.auth.repository.UserRepository;
import com.jobos.auth.security.RefreshTokenService;
import com.jobos.common.email.EmailService;
import com.jobos.common.exception.AuthException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

/**
 * Same security shape as RefreshTokenService: an opaque random token, only its SHA-256 hash
 * ever stored, single-use (marked via used_at rather than deleted, so there's an audit trail
 * of reset attempts). The forgot-password endpoint always responds identically whether or not
 * the email exists — see AuthController — so this service never leaks that distinction either.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PasswordResetService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String RATE_LIMIT_KEY_PREFIX = "password_reset_rate_limit:";
    private static final int MAX_REQUESTS_PER_WINDOW = 3;
    private static final Duration RATE_LIMIT_WINDOW = Duration.ofMinutes(15);

    private final PasswordResetTokenRepository tokenRepository;
    private final UserRepository userRepository;
    private final RefreshTokenService refreshTokenService;
    private final EmailService emailService;
    private final PasswordEncoder passwordEncoder;
    private final StringRedisTemplate redisTemplate;

    @Value("${jobos.frontend-base-url}")
    private String publicBaseUrl;

    @Value("${jobos.password-reset.token-ttl-minutes:60}")
    private long tokenTtlMinutes;

    /**
     * Always "succeeds" from the caller's perspective regardless of whether the email exists
     * or the rate limit was hit silently — see AuthController's javadoc for why enumeration
     * matters here. Actual email sending only happens if the account is real and under the
     * rate limit; both of those checks fail closed (silently) rather than surfacing to the caller.
     */
    @Transactional
    public void requestReset(String email) {
        String normalizedEmail = email.toLowerCase().trim();

        if (isRateLimited(normalizedEmail)) {
            log.info("Password reset rate-limited for {}", normalizedEmail);
            return;
        }

        Optional<User> userOpt = userRepository.findByEmailAndDeletedAtIsNull(normalizedEmail);
        if (userOpt.isEmpty()) {
            log.info("Password reset requested for unknown email {} - no-op", normalizedEmail);
            return;
        }
        User user = userOpt.get();

        if (user.getOauthProvider() != null) {
            // An OAuth-only account has no password to reset. Don't say so explicitly in any
            // response to the caller (enumeration risk again) - just don't send an email,
            // logged server-side only for support/debugging purposes.
            log.info("Password reset requested for OAuth-only account {} - no-op", normalizedEmail);
            return;
        }

        String rawToken = generateRawToken();
        PasswordResetToken token = PasswordResetToken.builder()
                .userId(user.getId())
                .tokenHash(sha256(rawToken))
                .expiresAt(Instant.now().plus(Duration.ofMinutes(tokenTtlMinutes)))
                .createdAt(Instant.now())
                .build();
        tokenRepository.save(token);

        String resetLink = publicBaseUrl + "/reset-password?token=" + rawToken;
        emailService.send(user.getEmail(), "Reset your JobOS password",
                "Click the link below to reset your password. This link expires in "
                        + tokenTtlMinutes + " minutes and can only be used once.<br><br>"
                        + "<a href=\"" + resetLink + "\">" + resetLink + "</a><br><br>"
                        + "If you didn't request this, you can safely ignore this email.");
    }

    @Transactional
    public void resetPassword(String rawToken, String newPassword) {
        PasswordResetToken token = tokenRepository.findByTokenHash(sha256(rawToken))
                .orElseThrow(() -> new AuthException("INVALID_RESET_TOKEN", "This reset link is invalid or has expired"));

        if (token.getUsedAt() != null) {
            throw new AuthException("INVALID_RESET_TOKEN", "This reset link has already been used");
        }
        if (token.getExpiresAt().isBefore(Instant.now())) {
            throw new AuthException("INVALID_RESET_TOKEN", "This reset link has expired");
        }

        User user = userRepository.findById(token.getUserId())
                .orElseThrow(() -> new AuthException("INVALID_RESET_TOKEN", "This reset link is invalid or has expired"));

        user.setPasswordHash(passwordEncoder.encode(newPassword));
        userRepository.save(user);

        token.setUsedAt(Instant.now());
        tokenRepository.save(token);

        // Force re-login everywhere — a password reset is exactly the moment you want every
        // existing session (including a potentially-compromised one) to stop working.
        refreshTokenService.revokeAllForUser(user.getId());
    }

    private boolean isRateLimited(String email) {
        String key = RATE_LIMIT_KEY_PREFIX + email;
        Long count = redisTemplate.opsForValue().increment(key);
        if (count != null && count == 1) {
            redisTemplate.expire(key, RATE_LIMIT_WINDOW);
        }
        return count != null && count > MAX_REQUESTS_PER_WINDOW;
    }

    private String generateRawToken() {
        byte[] bytes = new byte[48];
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
