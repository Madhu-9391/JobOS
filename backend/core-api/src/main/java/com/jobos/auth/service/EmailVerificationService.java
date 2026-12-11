package com.jobos.auth.service;

import com.jobos.auth.entity.EmailVerificationToken;
import com.jobos.auth.entity.User;
import com.jobos.auth.repository.EmailVerificationTokenRepository;
import com.jobos.auth.repository.UserRepository;
import com.jobos.common.email.EmailService;
import com.jobos.common.exception.AuthException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * Same shape as PasswordResetService: opaque random token, only its SHA-256 hash stored,
 * single-use. Unlike password reset, verification is a soft nudge rather than a hard gate —
 * nothing currently blocks an unverified user from using the app, matching how most products
 * actually behave at this stage (verify-to-unlock-everything is a product decision that adds
 * friction; this just makes the "verified" flag in the users table actually mean something,
 * rather than sitting there permanently false and unused for local accounts).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class EmailVerificationService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final EmailVerificationTokenRepository tokenRepository;
    private final UserRepository userRepository;
    private final EmailService emailService;

    @Value("${jobos.frontend-base-url}")
    private String publicBaseUrl;

    @Value("${jobos.email-verification.token-ttl-hours:24}")
    private long tokenTtlHours;

    @Transactional
    public void sendVerificationEmail(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AuthException("USER_NOT_FOUND", "User not found"));

        if (user.isEmailVerified()) {
            return; // already verified - nothing to do, and no need to leak that via an error
        }

        String rawToken = generateRawToken();
        EmailVerificationToken token = EmailVerificationToken.builder()
                .userId(user.getId())
                .tokenHash(sha256(rawToken))
                .expiresAt(Instant.now().plus(Duration.ofHours(tokenTtlHours)))
                .createdAt(Instant.now())
                .build();
        tokenRepository.save(token);

        String verifyLink = publicBaseUrl + "/verify-email?token=" + rawToken;
        try {
            emailService.send(user.getEmail(), "Verify your JobOS email",
                    "Click the link below to verify your email. This link expires in "
                            + tokenTtlHours + " hours.<br><br>"
                            + "<a href=\"" + verifyLink + "\">" + verifyLink + "</a>");
        } catch (EmailService.EmailSendException e) {
            // Keep registration successful when SMTP/MailHog is unavailable. This catch must
            // live inside this @Transactional method: catching the exception only in AuthService
            // is too late because the exception has already crossed the transactional proxy and
            // Spring may have marked the shared transaction rollback-only.
            log.warn("Could not send verification email for user {}. The user can request a resend.",
                    user.getId(), e);
        }
    }

    @Transactional
    public void verifyEmail(String rawToken) {
        EmailVerificationToken token = tokenRepository.findByTokenHash(sha256(rawToken))
                .orElseThrow(() -> new AuthException("INVALID_VERIFICATION_TOKEN", "This verification link is invalid or has expired"));

        if (token.getUsedAt() != null) {
            throw new AuthException("INVALID_VERIFICATION_TOKEN", "This verification link has already been used");
        }
        if (token.getExpiresAt().isBefore(Instant.now())) {
            throw new AuthException("INVALID_VERIFICATION_TOKEN", "This verification link has expired — request a new one");
        }

        User user = userRepository.findById(token.getUserId())
                .orElseThrow(() -> new AuthException("INVALID_VERIFICATION_TOKEN", "This verification link is invalid or has expired"));

        user.setEmailVerified(true);
        userRepository.save(user);

        token.setUsedAt(Instant.now());
        tokenRepository.save(token);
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
