package com.jobos.aiprovider.service;

import com.jobos.aiprovider.adapter.CloudProviderException;
import com.jobos.aiprovider.adapter.CloudProviderFactory;
import com.jobos.aiprovider.catalog.ModelCatalog;
import com.jobos.aiprovider.dto.TestResultResponse;
import com.jobos.aiprovider.entity.UserAiProvider;
import com.jobos.aiprovider.entity.UserAiProvider.TestStatus;
import com.jobos.common.crypto.SecretCipher;
import com.jobos.common.exception.AuthException;
import com.jobos.common.ratelimit.RateLimiter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * "Does this key work?" - one tiny real request to the provider, on its cheapest model. It spends
 * the user's own tokens and it probes a key, so it is rate limited per user. Deliberately not
 * transactional: no database transaction is held open during the network call.
 *
 * A failed test is a normal answer, not an error: the endpoint succeeds and reports FAILED with a
 * message that is safe to show (it can never contain the key).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ProviderConnectionTester {

    /** At most this many connection tests per user per window - each one spends the user's own tokens. */
    public static final int MAX_TESTS_PER_WINDOW = 10;
    public static final Duration WINDOW = Duration.ofHours(1);

    private static final String SYSTEM_PROMPT = "You are a connectivity check for an application. Answer with the single word OK.";
    private static final String USER_PROMPT = "Reply with the single word OK.";

    private final UserAiProviderService providerService;
    private final ModelCatalog catalog;
    private final CloudProviderFactory factory;
    private final RateLimiter rateLimiter;

    @org.springframework.beans.factory.annotation.Autowired
    private LiveModelInventory inventory;

    public TestResultResponse test(UUID userId, UUID providerId) {
        if (!rateLimiter.tryAcquire("ai_provider_test:" + userId, MAX_TESTS_PER_WINDOW, WINDOW)) {
            throw new AuthException("TOO_MANY_ATTEMPTS",
                    "You've tested your providers a lot in the last hour - please wait a while before testing again.");
        }

        UserAiProvider provider = providerService.getOwned(userId, providerId);
        String model = provider.getDefaultModel() != null
                ? provider.getDefaultModel()
                : catalog.cheapestModel(provider.getProviderType()).orElseThrow(
                        () -> new IllegalStateException("No model is configured for " + provider.getProviderType()));

        TestStatus status;
        String message;
        try {
            String key = providerService.decryptApiKey(provider);
            if (inventory == null) {
                factory.bind(provider.getProviderType(), key, model)
                        .chat(SYSTEM_PROMPT, List.of(Map.of("role", "user", "content", USER_PROMPT)));
            } else {
                var available = inventory.get(provider, key);
                if ("AUTH".equals(available.reason()) || "RATE_LIMIT".equals(available.reason())) {
                    throw new CloudProviderException(CloudProviderException.Kind.valueOf(available.reason()),
                            "Model discovery failed: " + available.reason());
                }
                var candidates = new java.util.LinkedHashSet<String>();
                if (provider.getDefaultModel() != null) candidates.add(provider.getDefaultModel());
                var ids = available.status() == LiveModelInventory.Status.UNAVAILABLE
                        ? catalog.modelOptions().getOrDefault(provider.getProviderType(), List.of())
                        : available.models();
                catalog.rankLive(com.jobos.common.ai.AiTaskType.ATS_KEYWORD_EXTRACTION,
                        Map.of(provider.getProviderType(), ids)).forEach(c -> candidates.add(c.model()));
                CloudProviderException last = null;
                boolean connected = false;
                int attempts = 0;
                for (String candidate : candidates) {
                    if (!inventory.allowed(provider, key, candidate)) continue;
                    if (++attempts > 3) break;
                    model = candidate;
                    try {
                        factory.bind(provider.getProviderType(), key, model, inventory.failureHandler(provider, key, model))
                                .chat(SYSTEM_PROMPT, List.of(Map.of("role", "user", "content", USER_PROMPT)));
                        connected = true; break;
                    } catch (CloudProviderException failure) {
                        last = failure;
                        if (failure.isProviderWide()) throw failure;
                    }
                }
                if (!connected) {
                    if (last != null) throw last;
                    throw new CloudProviderException(CloudProviderException.Kind.MODEL_UNAVAILABLE,
                            "No compatible model is available for this provider.");
                }
            }
            status = TestStatus.OK;
            message = "Connected - the key was accepted and " + model + " answered.";
        } catch (CloudProviderException e) {
            status = TestStatus.FAILED;
            message = e.getMessage();   // already scrubbed of the key and key-shaped strings
        } catch (SecretCipher.SecretCipherException e) {
            status = TestStatus.FAILED;
            message = "The stored key could not be read - please re-enter it.";
        } catch (RuntimeException e) {
            log.warn("Connection test for {} could not run ({})", provider.getProviderType(), e.getClass().getSimpleName());
            status = TestStatus.FAILED;
            message = "The test could not be run (" + e.getClass().getSimpleName() + ").";
        }

        providerService.recordTestResult(userId, providerId, status);
        return new TestResultResponse(status, message, model, Instant.now());
    }
}
