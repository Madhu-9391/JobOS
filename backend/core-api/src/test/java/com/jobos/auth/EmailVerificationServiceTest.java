package com.jobos.auth;

import com.jobos.auth.entity.EmailVerificationToken;
import com.jobos.auth.entity.User;
import com.jobos.auth.repository.EmailVerificationTokenRepository;
import com.jobos.auth.repository.UserRepository;
import com.jobos.auth.service.EmailVerificationService;
import com.jobos.common.email.EmailService;
import com.jobos.common.exception.AuthException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class EmailVerificationServiceTest {

    private EmailVerificationTokenRepository tokenRepository;
    private UserRepository userRepository;
    private EmailService emailService;
    private EmailVerificationService emailVerificationService;

    @BeforeEach
    void setUp() {
        tokenRepository = mock(EmailVerificationTokenRepository.class);
        userRepository = mock(UserRepository.class);
        emailService = mock(EmailService.class);

        emailVerificationService = new EmailVerificationService(tokenRepository, userRepository, emailService);
        ReflectionTestUtils.setField(emailVerificationService, "publicBaseUrl", "http://localhost:8080");
        ReflectionTestUtils.setField(emailVerificationService, "tokenTtlHours", 24L);
    }

    @Test
    void sendVerificationEmailSkipsAlreadyVerifiedUsers() {
        UUID userId = UUID.randomUUID();
        User verifiedUser = User.builder().id(userId).email("a@b.com").emailVerified(true).build();
        when(userRepository.findById(userId)).thenReturn(Optional.of(verifiedUser));

        emailVerificationService.sendVerificationEmail(userId);

        verify(emailService, never()).send(any(), any(), any());
        verify(tokenRepository, never()).save(any());
    }

    @Test
    void sendVerificationEmailSendsForUnverifiedUser() {
        UUID userId = UUID.randomUUID();
        User unverifiedUser = User.builder().id(userId).email("a@b.com").emailVerified(false).build();
        when(userRepository.findById(userId)).thenReturn(Optional.of(unverifiedUser));
        when(tokenRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        emailVerificationService.sendVerificationEmail(userId);

        verify(emailService).send(eq("a@b.com"), contains("Verify your JobOS email"), anyString());
        verify(tokenRepository).save(any(EmailVerificationToken.class));
    }

    @Test
    void verifyEmailRejectsAlreadyUsedToken() {
        EmailVerificationToken usedToken = EmailVerificationToken.builder()
                .id(UUID.randomUUID()).userId(UUID.randomUUID())
                .tokenHash("hash")
                .expiresAt(Instant.now().plusSeconds(3600))
                .usedAt(Instant.now().minusSeconds(60))
                .createdAt(Instant.now().minusSeconds(120))
                .build();
        when(tokenRepository.findByTokenHash(any())).thenReturn(Optional.of(usedToken));

        assertThrows(AuthException.class, () -> emailVerificationService.verifyEmail("some-token"));
        verify(userRepository, never()).save(any());
    }

    @Test
    void verifyEmailRejectsExpiredToken() {
        EmailVerificationToken expiredToken = EmailVerificationToken.builder()
                .id(UUID.randomUUID()).userId(UUID.randomUUID())
                .tokenHash("hash")
                .expiresAt(Instant.now().minusSeconds(60))
                .createdAt(Instant.now().minusSeconds(3600))
                .build();
        when(tokenRepository.findByTokenHash(any())).thenReturn(Optional.of(expiredToken));

        assertThrows(AuthException.class, () -> emailVerificationService.verifyEmail("some-token"));
    }

    @Test
    void verifyEmailSucceedsAndFlipsUserToVerified() {
        UUID userId = UUID.randomUUID();
        EmailVerificationToken validToken = EmailVerificationToken.builder()
                .id(UUID.randomUUID()).userId(userId)
                .tokenHash("hash")
                .expiresAt(Instant.now().plusSeconds(3600))
                .createdAt(Instant.now())
                .build();
        User user = User.builder().id(userId).email("a@b.com").emailVerified(false).build();

        when(tokenRepository.findByTokenHash(any())).thenReturn(Optional.of(validToken));
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));

        emailVerificationService.verifyEmail("some-token");

        assertTrue(user.isEmailVerified());
        assertNotNull(validToken.getUsedAt());
    }
}
