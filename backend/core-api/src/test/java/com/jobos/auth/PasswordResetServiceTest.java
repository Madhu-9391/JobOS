package com.jobos.auth;

import com.jobos.auth.entity.PasswordResetToken;
import com.jobos.auth.entity.User;
import com.jobos.auth.repository.PasswordResetTokenRepository;
import com.jobos.auth.repository.UserRepository;
import com.jobos.auth.security.RefreshTokenService;
import com.jobos.auth.service.PasswordResetService;
import com.jobos.common.email.EmailService;
import com.jobos.common.exception.AuthException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PasswordResetServiceTest {

    private PasswordResetTokenRepository tokenRepository;
    private UserRepository userRepository;
    private RefreshTokenService refreshTokenService;
    private EmailService emailService;
    private PasswordEncoder passwordEncoder;
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOperations;
    private PasswordResetService passwordResetService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        tokenRepository = mock(PasswordResetTokenRepository.class);
        userRepository = mock(UserRepository.class);
        refreshTokenService = mock(RefreshTokenService.class);
        emailService = mock(EmailService.class);
        passwordEncoder = mock(PasswordEncoder.class);
        redisTemplate = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        passwordResetService = new PasswordResetService(
                tokenRepository, userRepository, refreshTokenService, emailService, passwordEncoder, redisTemplate);
        ReflectionTestUtils.setField(passwordResetService, "publicBaseUrl", "http://localhost:8080");
        ReflectionTestUtils.setField(passwordResetService, "tokenTtlMinutes", 60L);
    }

    @Test
    void requestResetSendsEmailForRealLocalAccount() {
        String email = "jane@example.com";
        User user = User.builder().id(UUID.randomUUID()).email(email).oauthProvider(null).build();

        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(userRepository.findByEmailAndDeletedAtIsNull(email)).thenReturn(Optional.of(user));
        when(tokenRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        passwordResetService.requestReset(email);

        verify(emailService).send(eq(email), contains("Reset your JobOS password"), anyString());
        verify(tokenRepository).save(any(PasswordResetToken.class));
    }

    @Test
    void requestResetDoesNothingForOAuthOnlyAccountButDoesNotThrow() {
        String email = "oauth-user@example.com";
        User user = User.builder().id(UUID.randomUUID()).email(email).oauthProvider("google").build();

        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(userRepository.findByEmailAndDeletedAtIsNull(email)).thenReturn(Optional.of(user));

        assertDoesNotThrow(() -> passwordResetService.requestReset(email));
        verify(emailService, never()).send(any(), any(), any());
    }

    @Test
    void requestResetDoesNothingForUnknownEmailButDoesNotThrowOrLeakThatDistinction() {
        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(userRepository.findByEmailAndDeletedAtIsNull(any())).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> passwordResetService.requestReset("nobody@example.com"));
        verify(emailService, never()).send(any(), any(), any());
    }

    @Test
    void requestResetIsSilentlyNoOpWhenRateLimited() {
        String email = "spammed@example.com";
        when(valueOperations.increment(anyString())).thenReturn(4L); // over MAX_REQUESTS_PER_WINDOW=3

        passwordResetService.requestReset(email);

        verify(userRepository, never()).findByEmailAndDeletedAtIsNull(any());
        verify(emailService, never()).send(any(), any(), any());
    }

    @Test
    void resetPasswordRejectsAlreadyUsedToken() {
        PasswordResetToken usedToken = PasswordResetToken.builder()
                .id(UUID.randomUUID()).userId(UUID.randomUUID())
                .tokenHash("irrelevant-in-test-since-hash-computed-internally")
                .expiresAt(Instant.now().plusSeconds(3600))
                .usedAt(Instant.now().minusSeconds(60))
                .createdAt(Instant.now().minusSeconds(120))
                .build();

        when(tokenRepository.findByTokenHash(any())).thenReturn(Optional.of(usedToken));

        AuthException ex = assertThrows(AuthException.class,
                () -> passwordResetService.resetPassword("some-raw-token", "newPassword123"));
        assertTrue(ex.getMessage().contains("already been used"));
        verify(userRepository, never()).save(any());
    }

    @Test
    void resetPasswordRejectsExpiredToken() {
        PasswordResetToken expiredToken = PasswordResetToken.builder()
                .id(UUID.randomUUID()).userId(UUID.randomUUID())
                .tokenHash("hash")
                .expiresAt(Instant.now().minusSeconds(60))
                .createdAt(Instant.now().minusSeconds(3600))
                .build();

        when(tokenRepository.findByTokenHash(any())).thenReturn(Optional.of(expiredToken));

        assertThrows(AuthException.class,
                () -> passwordResetService.resetPassword("some-raw-token", "newPassword123"));
    }

    @Test
    void resetPasswordSucceedsAndRevokesAllSessions() {
        UUID userId = UUID.randomUUID();
        PasswordResetToken validToken = PasswordResetToken.builder()
                .id(UUID.randomUUID()).userId(userId)
                .tokenHash("hash")
                .expiresAt(Instant.now().plusSeconds(3600))
                .createdAt(Instant.now())
                .build();
        User user = User.builder().id(userId).email("jane@example.com").build();

        when(tokenRepository.findByTokenHash(any())).thenReturn(Optional.of(validToken));
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(passwordEncoder.encode(any())).thenReturn("bcrypt-hash");

        passwordResetService.resetPassword("some-raw-token", "newPassword123");

        assertEquals("bcrypt-hash", user.getPasswordHash());
        verify(refreshTokenService).revokeAllForUser(userId);
        assertNotNull(validToken.getUsedAt());
    }
}
