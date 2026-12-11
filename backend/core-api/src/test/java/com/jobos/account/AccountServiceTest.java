package com.jobos.account;

import com.jobos.account.service.AccountService;
import com.jobos.aiprovider.service.UserAiProviderService;
import com.jobos.discovery.service.DiscoveryPurger;
import com.jobos.application.repository.ApplicationRepository;
import com.jobos.auth.entity.User;
import com.jobos.auth.repository.UserRepository;
import com.jobos.auth.security.RefreshTokenService;
import com.jobos.common.exception.AuthException;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.referral.repository.ContactRepository;
import com.jobos.resume.repository.ResumeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AccountServiceTest {

    private UserRepository userRepository;
    private PasswordEncoder passwordEncoder;
    private RefreshTokenService refreshTokenService;
    private UserAiProviderService userAiProviderService;
    private DiscoveryPurger discoveryPurger;
    private AccountService accountService;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        passwordEncoder = mock(PasswordEncoder.class);
        refreshTokenService = mock(RefreshTokenService.class);
        userAiProviderService = mock(UserAiProviderService.class);
        discoveryPurger = mock(DiscoveryPurger.class);

        accountService = new AccountService(
                userRepository, passwordEncoder, refreshTokenService,
                mock(ResumeRepository.class), mock(ApplicationRepository.class),
                mock(ContactRepository.class), mock(JobRepository.class),
                userAiProviderService,
                discoveryPurger
        );
    }

    @Test
    void deleteAccountRejectsWrongPasswordForLocalAccount() {
        UUID userId = UUID.randomUUID();
        User user = User.builder().id(userId).email("a@b.com").passwordHash("hashed").oauthProvider(null).build();
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("wrong-password", "hashed")).thenReturn(false);

        assertThrows(AuthException.class, () -> accountService.deleteAccount(userId, "wrong-password"));
        verify(userRepository, never()).save(any());
        verify(refreshTokenService, never()).revokeAllForUser(any());
    }

    @Test
    void deleteAccountRejectsMissingPasswordForLocalAccount() {
        UUID userId = UUID.randomUUID();
        User user = User.builder().id(userId).email("a@b.com").passwordHash("hashed").oauthProvider(null).build();
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));

        assertThrows(AuthException.class, () -> accountService.deleteAccount(userId, null));
        verify(userRepository, never()).save(any());
    }

    @Test
    void deleteAccountSucceedsWithCorrectPasswordForLocalAccount() {
        UUID userId = UUID.randomUUID();
        User user = User.builder().id(userId).email("a@b.com").passwordHash("hashed").oauthProvider(null).build();
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("correct-password", "hashed")).thenReturn(true);

        accountService.deleteAccount(userId, "correct-password");

        assertNotNull(user.getDeletedAt());
        verify(userRepository).save(user);
        verify(refreshTokenService).revokeAllForUser(userId);
    }

    @Test
    void deleteAccountSkipsPasswordCheckForOAuthAccount() {
        UUID userId = UUID.randomUUID();
        User oauthUser = User.builder().id(userId).email("a@b.com").oauthProvider("google").build();
        when(userRepository.findById(userId)).thenReturn(Optional.of(oauthUser));

        accountService.deleteAccount(userId, null);

        assertNotNull(oauthUser.getDeletedAt());
        verify(refreshTokenService).revokeAllForUser(userId);
        verify(passwordEncoder, never()).matches(any(), any());
    }

    @Test
    void deleteAccountThrowsForAlreadyDeletedAccount() {
        UUID userId = UUID.randomUUID();
        User alreadyDeleted = User.builder().id(userId).email("a@b.com").deletedAt(Instant.now()).build();
        when(userRepository.findById(userId)).thenReturn(Optional.of(alreadyDeleted));

        assertThrows(AuthException.class, () -> accountService.deleteAccount(userId, "whatever"));
    }

    @Test
    void deleteAccountPurgesAiProviderKeysAndDiscoveryData() {
        UUID userId = UUID.randomUUID();
        // An OAuth account skips the password re-confirmation, keeping this test about the purge.
        User user = User.builder().id(userId).email("a@example.com").oauthProvider("GOOGLE").build();
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));

        accountService.deleteAccount(userId, null);

        verify(userAiProviderService).purgeAllForUser(userId);
        verify(discoveryPurger).purgeAllForUser(userId);   // the user's own Apify token and sources go too
    }
}
