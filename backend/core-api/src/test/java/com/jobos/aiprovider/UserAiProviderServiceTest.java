package com.jobos.aiprovider;

import com.jobos.aiprovider.dto.CreateProviderRequest;
import com.jobos.aiprovider.dto.ProviderResponse;
import com.jobos.aiprovider.dto.UpdateProviderRequest;
import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.aiprovider.entity.UserAiProvider;
import com.jobos.aiprovider.repository.UserAiProviderRepository;
import com.jobos.aiprovider.repository.UserAiRoutingRepository;
import com.jobos.aiprovider.service.UserAiProviderService;
import com.jobos.auth.entity.User;
import com.jobos.auth.repository.UserRepository;
import com.jobos.common.audit.AuditService;
import com.jobos.common.crypto.AesGcmSecretCipher;
import com.jobos.common.crypto.SecretCipher;
import com.jobos.common.exception.AuthException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class UserAiProviderServiceTest {

    private static final String KEY = "sk-test-1234567890abcdef";

    private UserAiProviderRepository providerRepository;
    private UserAiRoutingRepository routingRepository;
    private AuditService auditService;
    private AesGcmSecretCipher cipher;
    private UserAiProviderService service;
    private UserRepository userRepository;
    private User user;
    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        providerRepository = mock(UserAiProviderRepository.class);
        routingRepository = mock(UserAiRoutingRepository.class);
        auditService = mock(AuditService.class);
        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        cipher = new AesGcmSecretCipher(Base64.getEncoder().encodeToString(raw));
        userRepository = mock(UserRepository.class);
        user = User.builder().id(userId).build();   // aiCloudEnabled starts false
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        service = new UserAiProviderService(providerRepository, routingRepository, cipher, auditService, userRepository);
        when(providerRepository.save(any(UserAiProvider.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private UserAiProvider existingProvider(ProviderType type, String key) {
        return UserAiProvider.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .providerType(type)
                .encryptedApiKey(cipher.encrypt(key, userId + "|" + type.name()))
                .keyVersion(cipher.currentKeyVersion())
                .keyLast4(key.substring(key.length() - 4))
                .enabled(true)
                .cloudConsentAt(Instant.now())
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .lastTestStatus(UserAiProvider.TestStatus.OK)
                .lastTestedAt(Instant.now())
                .build();
    }

    @SuppressWarnings("unchecked")
    private Map<String, ?> capturedAuditMetadata(String action) {
        ArgumentCaptor<Map<String, ?>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(auditService).record(eq(userId), eq(action), metadata.capture());
        return metadata.getValue();
    }

    @Test
    void createStoresOnlyCiphertextAndTheLastFourCharacters() {
        ProviderResponse response = service.create(userId,
                new CreateProviderRequest(ProviderType.ANTHROPIC, "  " + KEY + "  ", null, true));

        ArgumentCaptor<UserAiProvider> saved = ArgumentCaptor.forClass(UserAiProvider.class);
        verify(providerRepository).save(saved.capture());
        UserAiProvider stored = saved.getValue();

        assertEquals("cdef", stored.getKeyLast4());
        assertEquals("cdef", response.keyLast4());
        assertEquals(KEY, cipher.decrypt(stored.getEncryptedApiKey(), stored.getKeyVersion(), userId + "|ANTHROPIC"));
        assertFalse(new String(stored.getEncryptedApiKey(), java.nio.charset.StandardCharsets.ISO_8859_1).contains(KEY));
        assertTrue(stored.isEnabled());
        assertNotNull(stored.getCloudConsentAt());
    }

    @Test
    void createRefusesWithoutExplicitCloudConsent() {
        AuthException ex = assertThrows(AuthException.class, () ->
                service.create(userId, new CreateProviderRequest(ProviderType.OPENAI, KEY, null, false)));
        assertEquals("CLOUD_CONSENT_REQUIRED", ex.getErrorCode());
        verify(providerRepository, never()).save(any());
    }

    @Test
    void createRejectsASecondKeyForTheSameProvider() {
        when(providerRepository.findByUserIdAndProviderType(userId, ProviderType.GEMINI))
                .thenReturn(Optional.of(existingProvider(ProviderType.GEMINI, KEY)));

        AuthException ex = assertThrows(AuthException.class, () ->
                service.create(userId, new CreateProviderRequest(ProviderType.GEMINI, KEY, null, true)));
        assertEquals("PROVIDER_ALREADY_EXISTS", ex.getErrorCode());
    }

    @Test
    void createRejectsTooShortOrBlankKeys() {
        for (String bad : new String[]{"", "   ", "short"}) {
            AuthException ex = assertThrows(AuthException.class, () ->
                    service.create(userId, new CreateProviderRequest(ProviderType.OPENAI, bad, null, true)));
            assertEquals("INVALID_API_KEY", ex.getErrorCode());
        }
    }

    @Test
    void blankModelOverrideIsStoredAsNoOverride() {
        service.create(userId, new CreateProviderRequest(ProviderType.OPENAI, KEY, "   ", true));
        ArgumentCaptor<UserAiProvider> saved = ArgumentCaptor.forClass(UserAiProvider.class);
        verify(providerRepository).save(saved.capture());
        assertNull(saved.getValue().getDefaultModel());
    }

    @Test
    void createRejectsKeysContainingWhitespaceOrControlCharacters() {
        for (String bad : new String[]{"sk-has a space-1234", "sk-line\nbreak-12345", "sk-tab\there-12345", "sk-caf\u00e9-1234567"}) {
            AuthException ex = assertThrows(AuthException.class, () ->
                    service.create(userId, new CreateProviderRequest(ProviderType.OPENAI, bad, null, true)));
            assertEquals("INVALID_API_KEY", ex.getErrorCode());
        }
    }

    @Test
    void createAndUpdateRejectModelIdsThatCouldAlterAUrlOrBody() {
        for (String bad : new String[]{"a b", "x;y", "m?x=1", "m#frag", "a\\b"}) {
            AuthException ex = assertThrows(AuthException.class, () ->
                    service.create(userId, new CreateProviderRequest(ProviderType.OPENAI, KEY, bad, true)));
            assertEquals("INVALID_MODEL", ex.getErrorCode());
        }
        UserAiProvider existing = existingProvider(ProviderType.OPENAI, KEY);
        when(providerRepository.findByIdAndUserId(existing.getId(), userId)).thenReturn(Optional.of(existing));
        assertEquals("INVALID_MODEL", assertThrows(AuthException.class, () ->
                service.update(userId, existing.getId(), new UpdateProviderRequest(null, "bad model", null))).getErrorCode());
    }

    @Test
    void createAcceptsRealWorldModelIds() {
        for (String ok : new String[]{"gpt-4o", "claude-3-5-sonnet-20241022", "gemini-2.0-flash",
                "meta-llama/Llama-3.3-70B-Instruct-Turbo", "deepseek/deepseek-r1:free"}) {
            service.create(userId, new CreateProviderRequest(ProviderType.OPENROUTER, KEY, ok, true));
        }
    }

    @Test
    void addingTheFirstProviderSwitchesCloudUseOnBecauseConsentWasGiven() {
        assertFalse(user.isAiCloudEnabled());

        service.create(userId, new CreateProviderRequest(ProviderType.OPENAI, KEY, null, true));

        assertTrue(user.isAiCloudEnabled());
        verify(userRepository).save(user);
        verify(auditService).record(eq(userId), eq("AI_CLOUD_ENABLED"), anyMap());
    }

    @Test
    void aLaterProviderNeverOverridesAnExplicitPrivacyChoice() {
        when(providerRepository.findByUserIdOrderByCreatedAtAsc(userId))
                .thenReturn(List.of(existingProvider(ProviderType.OPENAI, KEY)));
        user.setAiCloudEnabled(false);   // the user turned cloud use off on purpose

        service.create(userId, new CreateProviderRequest(ProviderType.GEMINI, KEY, null, true));

        assertFalse(user.isAiCloudEnabled());
        verify(userRepository, never()).save(any());
    }

    @Test
    void theCloudSwitchTogglesAndIsAuditedOnlyWhenItActuallyChanges() {
        service.setCloudEnabled(userId, true);
        service.setCloudEnabled(userId, true);
        assertTrue(service.isCloudEnabled(userId));
        service.setCloudEnabled(userId, false);
        assertFalse(service.isCloudEnabled(userId));

        verify(auditService, times(1)).record(eq(userId), eq("AI_CLOUD_ENABLED"), anyMap());
        verify(auditService, times(1)).record(eq(userId), eq("AI_CLOUD_DISABLED"), anyMap());
    }

    @Test
    void anUnknownUserHasCloudOffAndCannotChangeIt() {
        UUID stranger = UUID.randomUUID();
        when(userRepository.findById(stranger)).thenReturn(Optional.empty());

        assertFalse(service.isCloudEnabled(stranger));
        assertEquals("USER_NOT_FOUND", assertThrows(AuthException.class,
                () -> service.setCloudEnabled(stranger, true)).getErrorCode());
    }

    @Test
    void auditEntriesNeverContainTheKey() {
        service.create(userId, new CreateProviderRequest(ProviderType.OPENAI, KEY, null, true));
        Map<String, ?> metadata = capturedAuditMetadata("AI_PROVIDER_ADDED");
        assertFalse(metadata.toString().contains(KEY));
        assertEquals("OPENAI", metadata.get("providerType"));
    }

    @Test
    void updateRotatesTheKeyAndClearsTheOldTestResult() {
        UserAiProvider existing = existingProvider(ProviderType.OPENAI, KEY);
        byte[] oldBlob = existing.getEncryptedApiKey();
        when(providerRepository.findByIdAndUserId(existing.getId(), userId)).thenReturn(Optional.of(existing));

        service.update(userId, existing.getId(), new UpdateProviderRequest("sk-brand-new-key-9999", null, null));

        assertFalse(java.util.Arrays.equals(oldBlob, existing.getEncryptedApiKey()));
        assertEquals("9999", existing.getKeyLast4());
        assertEquals("sk-brand-new-key-9999",
                cipher.decrypt(existing.getEncryptedApiKey(), existing.getKeyVersion(), userId + "|OPENAI"));
        assertNull(existing.getLastTestStatus());
        assertNull(existing.getLastTestedAt());
        assertEquals(List.of("apiKey"), capturedAuditMetadata("AI_PROVIDER_UPDATED").get("changed"));
    }

    @Test
    void updateCanDisableAProviderAndClearTheModelOverride() {
        UserAiProvider existing = existingProvider(ProviderType.GROQ, KEY);
        existing.setDefaultModel("some-model");
        when(providerRepository.findByIdAndUserId(existing.getId(), userId)).thenReturn(Optional.of(existing));

        service.update(userId, existing.getId(), new UpdateProviderRequest(null, "", false));

        assertFalse(existing.isEnabled());
        assertNull(existing.getDefaultModel());
    }

    @Test
    void updateWithNothingToChangeWritesAndAuditsNothing() {
        UserAiProvider existing = existingProvider(ProviderType.GROQ, KEY);
        when(providerRepository.findByIdAndUserId(existing.getId(), userId)).thenReturn(Optional.of(existing));

        service.update(userId, existing.getId(), new UpdateProviderRequest(null, null, true));

        verify(providerRepository, never()).save(any());
        verify(auditService, never()).record(any(), any(), anyMap());
    }

    @Test
    void anotherUsersProviderLooksLikeItDoesNotExist() {
        UUID providerId = UUID.randomUUID();
        when(providerRepository.findByIdAndUserId(providerId, userId)).thenReturn(Optional.empty());

        assertEquals("PROVIDER_NOT_FOUND", assertThrows(AuthException.class,
                () -> service.update(userId, providerId, new UpdateProviderRequest(null, null, false))).getErrorCode());
        assertEquals("PROVIDER_NOT_FOUND", assertThrows(AuthException.class,
                () -> service.delete(userId, providerId)).getErrorCode());
    }

    @Test
    void deleteRemovesTheProviderAndAudits() {
        UserAiProvider existing = existingProvider(ProviderType.DEEPSEEK, KEY);
        when(providerRepository.findByIdAndUserId(existing.getId(), userId)).thenReturn(Optional.of(existing));

        service.delete(userId, existing.getId());

        verify(providerRepository).delete(existing);
        assertEquals("DEEPSEEK", capturedAuditMetadata("AI_PROVIDER_REMOVED").get("providerType"));
    }

    @Test
    void listReturnsOnlyTheCallersProvidersWithoutAnyKeyMaterial() {
        when(providerRepository.findByUserIdOrderByCreatedAtAsc(userId))
                .thenReturn(List.of(existingProvider(ProviderType.OPENAI, KEY)));

        List<ProviderResponse> result = service.list(userId);

        assertEquals(1, result.size());
        assertEquals("cdef", result.get(0).keyLast4());
        assertFalse(result.get(0).toString().contains(KEY));
    }

    @Test
    void purgeDeletesRoutingThenProvidersAndAuditsTheCount() {
        when(providerRepository.findByUserIdOrderByCreatedAtAsc(userId)).thenReturn(List.of(
                existingProvider(ProviderType.OPENAI, KEY), existingProvider(ProviderType.GEMINI, KEY)));

        service.purgeAllForUser(userId);

        var order = inOrder(routingRepository, providerRepository);
        order.verify(routingRepository).deleteByUserId(userId);
        order.verify(providerRepository).deleteByUserId(userId);
        assertEquals(2, capturedAuditMetadata("AI_PROVIDERS_PURGED").get("count"));
    }

    @Test
    void purgeForAUserWithNoProvidersStaysQuiet() {
        when(providerRepository.findByUserIdOrderByCreatedAtAsc(userId)).thenReturn(List.of());
        service.purgeAllForUser(userId);
        verify(auditService, never()).record(any(), any(), anyMap());
    }

    @Test
    void decryptApiKeyRoundTripsButRefusesABlobMovedToAnotherUser() {
        UserAiProvider mine = existingProvider(ProviderType.OPENAI, KEY);
        assertEquals(KEY, service.decryptApiKey(mine));

        UserAiProvider moved = UserAiProvider.builder()
                .userId(UUID.randomUUID())                    // someone else's row...
                .providerType(mine.getProviderType())
                .encryptedApiKey(mine.getEncryptedApiKey())   // ...holding my ciphertext
                .keyVersion(mine.getKeyVersion())
                .build();
        assertThrows(SecretCipher.SecretCipherException.class, () -> service.decryptApiKey(moved));
    }
}
