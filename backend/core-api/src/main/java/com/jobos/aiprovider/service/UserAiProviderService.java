package com.jobos.aiprovider.service;

import com.jobos.aiprovider.dto.CreateProviderRequest;
import com.jobos.aiprovider.dto.ProviderResponse;
import com.jobos.aiprovider.dto.RoutingResponse;
import com.jobos.aiprovider.dto.UpdateProviderRequest;
import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.aiprovider.entity.UserAiProvider;
import com.jobos.aiprovider.entity.UserAiRouting;
import com.jobos.aiprovider.repository.UserAiProviderRepository;
import com.jobos.aiprovider.repository.UserAiRoutingRepository;
import com.jobos.auth.entity.User;
import com.jobos.auth.repository.UserRepository;
import com.jobos.common.ai.AiTaskType;
import com.jobos.common.audit.AuditService;
import com.jobos.common.crypto.SecretCipher;
import com.jobos.common.exception.AuthException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Manages a user's own AI provider keys. Every lookup is scoped to the owner, keys exist only as
 * ciphertext bound to (user, provider), nothing here ever logs or returns a key, and every
 * change is audited by WHAT changed - never the value.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class UserAiProviderService {

    public static final UUID LOCAL_PROVIDER_ID = new UUID(0,0);
    private static final int MIN_KEY_LENGTH = 8;
    // Real provider keys are printable ASCII with no spaces; anything else (e.g. a CR/LF) is rejected
    // outright because the key ends up in an HTTP header.
    private static final Pattern KEY_CHARS = Pattern.compile("[\\x21-\\x7E]+");
    // The model id can end up in a URL path or request body, so only id-like characters are allowed.
    private static final Pattern MODEL_CHARS = Pattern.compile("[A-Za-z0-9._:/-]{1,100}");

    private final UserAiProviderRepository providerRepository;
    private final UserAiRoutingRepository routingRepository;
    private final SecretCipher secretCipher;
    private final AuditService auditService;
    private final UserRepository userRepository;

    @Transactional(readOnly = true)
    public List<ProviderResponse> list(UUID userId) {
        return providerRepository.findByUserIdOrderByCreatedAtAsc(userId).stream()
                .map(UserAiProviderService::toResponse)
                .toList();
    }

    @Transactional
    public ProviderResponse create(UUID userId, CreateProviderRequest request) {
        if (!request.cloudConsent()) {
            throw new AuthException("CLOUD_CONSENT_REQUIRED",
                    "Adding a provider sends your resume and job data to that company - please confirm you agree.");
        }
        providerRepository.findByUserIdAndProviderType(userId, request.providerType()).ifPresent(existing -> {
            throw new AuthException("PROVIDER_ALREADY_EXISTS",
                    "You have already added this provider - update its key instead.");
        });

        String apiKey = requireUsableKey(request.apiKey());
        boolean firstProvider = providerRepository.findByUserIdOrderByCreatedAtAsc(userId).isEmpty();
        Instant now = Instant.now();
        UserAiProvider saved = providerRepository.save(UserAiProvider.builder()
                .userId(userId)
                .providerType(request.providerType())
                .encryptedApiKey(secretCipher.encrypt(apiKey, aad(userId, request.providerType())))
                .keyVersion(secretCipher.currentKeyVersion())
                .keyLast4(last4(apiKey))
                .defaultModel(normalizeModel(request.defaultModel()))
                .enabled(true)
                .cloudConsentAt(now)
                .createdAt(now)
                .updatedAt(now)
                .build());

        auditService.record(userId, "AI_PROVIDER_ADDED", Map.of("providerType", request.providerType().name()));
        if (firstProvider) {
            // Adding a first provider required explicit consent, so that IS the opt-in. A later
            // provider never touches the switch - the user may have deliberately turned it off.
            setCloudEnabled(userId, true);
        }
        return toResponse(saved);
    }

    @Transactional
    public ProviderResponse update(UUID userId, UUID providerId, UpdateProviderRequest request) {
        UserAiProvider provider = findOwned(userId, providerId);
        List<String> changed = new ArrayList<>();

        if (request.apiKey() != null) {
            String apiKey = requireUsableKey(request.apiKey());
            provider.setEncryptedApiKey(secretCipher.encrypt(apiKey, aad(userId, provider.getProviderType())));
            provider.setKeyVersion(secretCipher.currentKeyVersion());
            provider.setKeyLast4(last4(apiKey));
            // The old test result described the old key.
            provider.setLastTestStatus(null);
            provider.setLastTestedAt(null);
            changed.add("apiKey");
        }
        if (request.defaultModel() != null) {
            provider.setDefaultModel(normalizeModel(request.defaultModel()));
            changed.add("defaultModel");
        }
        if (request.enabled() != null && request.enabled() != provider.isEnabled()) {
            provider.setEnabled(request.enabled());
            changed.add("enabled");
        }
        if (changed.isEmpty()) {
            return toResponse(provider);
        }

        provider.setUpdatedAt(Instant.now());
        UserAiProvider saved = providerRepository.save(provider);
        auditService.record(userId, "AI_PROVIDER_UPDATED",
                Map.of("providerType", saved.getProviderType().name(), "changed", changed));
        return toResponse(saved);
    }

    @Transactional
    public void delete(UUID userId, UUID providerId) {
        UserAiProvider provider = findOwned(userId, providerId);
        providerRepository.delete(provider);
        auditService.record(userId, "AI_PROVIDER_REMOVED", Map.of("providerType", provider.getProviderType().name()));
    }

    /**
     * Called when an account is deleted or disabled: stored keys do not outlive the account.
     * Routing rows go first (they point at providers), then the providers themselves.
     */
    @Transactional
    public void purgeAllForUser(UUID userId) {
        int count = providerRepository.findByUserIdOrderByCreatedAtAsc(userId).size();
        routingRepository.deleteByUserId(userId);
        providerRepository.deleteByUserId(userId);
        if (count > 0) {
            auditService.record(userId, "AI_PROVIDERS_PURGED", Map.of("count", count));
            log.info("Purged {} stored AI provider key(s) for user {}", count, userId);
        }
    }

    /** The caller's own provider, or PROVIDER_NOT_FOUND - never anyone else's. */
    public UserAiProvider getOwned(UUID userId, UUID providerId) {
        return findOwned(userId, providerId);
    }

    /** Remembers the outcome of a connection test (never anything about the key itself). */
    @Transactional
    public void recordTestResult(UUID userId, UUID providerId, UserAiProvider.TestStatus status) {
        UserAiProvider provider = findOwned(userId, providerId);
        Instant now = Instant.now();
        provider.setLastTestStatus(status);
        provider.setLastTestedAt(now);
        provider.setUpdatedAt(now);
        providerRepository.save(provider);
        auditService.record(userId, "AI_PROVIDER_TESTED",
                Map.of("providerType", provider.getProviderType().name(), "result", status.name()));
    }

    /** Every routable task with the provider this user pinned for it, if any. */
    @Transactional(readOnly = true)
    public List<RoutingResponse> listPins(UUID userId) {
        Map<UUID, UserAiProvider> providersById = new HashMap<>();
        providerRepository.findByUserIdOrderByCreatedAtAsc(userId).forEach(p -> providersById.put(p.getId(), p));
        Map<AiTaskType, UserAiRouting> pins = new EnumMap<>(AiTaskType.class);
        routingRepository.findByUserId(userId).forEach(r -> pins.put(r.getTask(), r));

        List<RoutingResponse> result = new ArrayList<>();
        for (AiTaskType task : AiTaskType.values()) {
            if (task.isPinnedToDefaultProvider()) {
                continue;   // embeddings always run locally, so there is nothing to choose
            }
            UserAiRouting pin = pins.get(task);
            UserAiProvider provider = pin == null || pin.getProviderId() == null ? null : providersById.get(pin.getProviderId());
            result.add(pin != null && pin.isLocalOnly() ? new RoutingResponse(task,LOCAL_PROVIDER_ID,null,pin.getModelId(),true) : toRoutingResponse(task, provider, provider == null ? null : pin.getModelId()));
        }
        return result;
    }

    /** Pins a provider to try first for one task; a null providerId clears the pin. */
    @Transactional
    public RoutingResponse setPin(UUID userId, AiTaskType task, UUID providerId) {
        return setPin(userId, task, providerId, null);
    }

    @Transactional
    public RoutingResponse setPin(UUID userId, AiTaskType task, UUID providerId, String modelId) {
        if (task.isPinnedToDefaultProvider()) {
            throw new AuthException("TASK_NOT_ROUTABLE", "That task always runs on the local model.");
        }
        boolean local = LOCAL_PROVIDER_ID.equals(providerId);
        UserAiProvider provider = providerId == null || local ? null : findOwned(userId, providerId);
        String model = normalizeModel(modelId);
        if (provider == null && !local && model != null) {
            throw new AuthException("MODEL_PROVIDER_REQUIRED", "Choose a provider before selecting a model.");
        }
        if (provider != null && !provider.isEnabled()) {
            throw new AuthException("AI_PROVIDER_DISABLED", "Enable the provider before selecting it.");
        }
        var existing = routingRepository.findByUserIdAndTask(userId, task);

        if (provider == null && !local) {
            existing.ifPresent(routingRepository::delete);
            auditService.record(userId, "AI_ROUTING_CLEARED", Map.of("task", task.name()));
        } else {
            UserAiRouting pin = existing.orElseGet(() -> UserAiRouting.builder().userId(userId).task(task).build());
            pin.setProviderId(local ? null : provider.getId());
            pin.setLocalOnly(local);
            pin.setModelId(model);
            pin.setUpdatedAt(Instant.now());
            routingRepository.save(pin);
            auditService.record(userId, "AI_ROUTING_PINNED",
                    Map.of("task", task.name(), "providerType", local ? "OLLAMA" : provider.getProviderType().name(),
                            "explicitModel", model != null));
        }
        return local ? new RoutingResponse(task,LOCAL_PROVIDER_ID,null,model,true) : toRoutingResponse(task, provider, model);
    }

    private static RoutingResponse toRoutingResponse(AiTaskType task, UserAiProvider provider, String modelId) {
        return new RoutingResponse(task, provider == null ? null : provider.getId(),
                provider == null ? null : provider.getProviderType(), provider == null ? null : modelId);
    }

    /** The master privacy switch: when off, nothing is ever sent to a cloud provider, even with keys stored. */
    @Transactional(readOnly = true)
    public boolean isCloudEnabled(UUID userId) {
        return userRepository.findById(userId).map(User::isAiCloudEnabled).orElse(false);
    }

    @Transactional
    public void setCloudEnabled(UUID userId, boolean enabled) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AuthException("USER_NOT_FOUND", "User not found"));
        if (user.isAiCloudEnabled() == enabled) {
            return;
        }
        user.setAiCloudEnabled(enabled);
        userRepository.save(user);
        auditService.record(userId, enabled ? "AI_CLOUD_ENABLED" : "AI_CLOUD_DISABLED", Map.of());
    }

    /** For the adapters: the plaintext key, decrypted only at the moment of use and never cached. */
    public String decryptApiKey(UserAiProvider provider) {
        return secretCipher.decrypt(provider.getEncryptedApiKey(), provider.getKeyVersion(),
                aad(provider.getUserId(), provider.getProviderType()));
    }

    /** Binds a ciphertext to its owner and provider so it cannot be copied to another row. */
    static String aad(UUID userId, ProviderType providerType) {
        return userId + "|" + providerType.name();
    }

    private UserAiProvider findOwned(UUID userId, UUID providerId) {
        return providerRepository.findByIdAndUserId(providerId, userId)
                .orElseThrow(() -> new AuthException("PROVIDER_NOT_FOUND", "AI provider not found"));
    }

    private static String requireUsableKey(String rawKey) {
        String key = rawKey == null ? "" : rawKey.trim();
        if (key.length() < MIN_KEY_LENGTH || !KEY_CHARS.matcher(key).matches()) {
            throw new AuthException("INVALID_API_KEY", "That doesn't look like a valid API key.");
        }
        return key;
    }

    private static String last4(String apiKey) {
        return apiKey.substring(Math.max(0, apiKey.length() - 4));
    }

    private static String normalizeModel(String model) {
        if (model == null) return null;
        String trimmed = model.trim();
        if (trimmed.isEmpty()) return null;
        if (!MODEL_CHARS.matcher(trimmed).matches()) {
            throw new AuthException("INVALID_MODEL", "That model id contains characters that are not allowed.");
        }
        return trimmed;
    }

    private static ProviderResponse toResponse(UserAiProvider p) {
        return new ProviderResponse(p.getId(), p.getProviderType(), p.getKeyLast4(), p.getDefaultModel(),
                p.isEnabled(), p.getCloudConsentAt(), p.getLastTestStatus(), p.getLastTestedAt(), p.getCreatedAt());
    }
}
