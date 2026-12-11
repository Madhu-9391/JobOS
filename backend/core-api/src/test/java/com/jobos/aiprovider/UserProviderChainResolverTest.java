package com.jobos.aiprovider;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.aiprovider.adapter.BoundCloudProvider;
import com.jobos.aiprovider.adapter.CloudAiAdapter;
import com.jobos.aiprovider.adapter.CloudProviderFactory;
import com.jobos.aiprovider.adapter.ProviderCall;
import com.jobos.aiprovider.catalog.ModelCatalog;
import com.jobos.aiprovider.config.AiCatalogProperties;
import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.aiprovider.entity.UserAiProvider;
import com.jobos.aiprovider.entity.UserAiRouting;
import com.jobos.aiprovider.repository.UserAiProviderRepository;
import com.jobos.aiprovider.repository.UserAiRoutingRepository;
import com.jobos.aiprovider.service.UserAiProviderService;
import com.jobos.aiprovider.service.UserProviderChainResolver;
import com.jobos.common.ai.AiCallContext;
import com.jobos.common.ai.AiCapability;
import com.jobos.common.ai.AiProvider;
import com.jobos.common.ai.AiResult;
import com.jobos.common.ai.AiTaskType;
import com.jobos.common.crypto.SecretCipher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UserProviderChainResolverTest {

    /** Serves every provider type; never actually called - these tests only inspect the chain. */
    private static final CloudAiAdapter ANY_ADAPTER = new CloudAiAdapter() {
        @Override public Set<ProviderType> supportedTypes() { return EnumSet.allOf(ProviderType.class); }
        @Override public AiResult<String> chat(ProviderCall call, String s, List<Map<String, String>> h) { throw new UnsupportedOperationException(); }
        @Override public AiResult<JsonNode> generateJson(ProviderCall call, String s, String u) { throw new UnsupportedOperationException(); }
    };

    private final UUID userId = UUID.randomUUID();
    private UserAiProviderService providerService;
    private UserAiProviderRepository providerRepository;
    private UserAiRoutingRepository routingRepository;
    private UserProviderChainResolver resolver;

    @BeforeEach
    void setUp() {
        providerService = mock(UserAiProviderService.class);
        providerRepository = mock(UserAiProviderRepository.class);
        routingRepository = mock(UserAiRoutingRepository.class);
        resolver = new UserProviderChainResolver(providerService, providerRepository, routingRepository,
                new ModelCatalog(new AiCatalogProperties()), new CloudProviderFactory(List.of(ANY_ADAPTER)));
        when(providerService.isCloudEnabled(userId)).thenReturn(true);
        when(providerService.decryptApiKey(any(UserAiProvider.class))).thenAnswer(inv ->
                "key-for-" + ((UserAiProvider) inv.getArgument(0)).getProviderType().name().toLowerCase() + "-123456");
    }

    private UserAiProvider row(ProviderType type, boolean enabled, String modelOverride) {
        return UserAiProvider.builder().id(UUID.randomUUID()).userId(userId).providerType(type)
                .enabled(enabled).defaultModel(modelOverride).build();
    }

    private void userHas(UserAiProvider... rows) {
        when(providerRepository.findByUserIdOrderByCreatedAtAsc(userId)).thenReturn(List.of(rows));
    }

    private List<String> chain(AiTaskType task) {
        return resolver.candidatesFor(AiCallContext.of(task, userId), AiCapability.JSON_GENERATION).stream()
                .map(p -> p.getName() + ":" + ((BoundCloudProvider) p).getModel())
                .toList();
    }

    @Test
    void cloudSwitchedOffMeansNoCloudModelsAndNoQueries() {
        when(providerService.isCloudEnabled(userId)).thenReturn(false);

        assertTrue(chain(AiTaskType.RESUME_TAILORING).isEmpty());
        verify(providerRepository, never()).findByUserIdOrderByCreatedAtAsc(any());
    }

    @Test
    void liveInventoryReplacesStaleCatalogAndPrivacyPreventsDiscovery() throws Exception {
        var provider=row(ProviderType.GEMINI,true,null);
        userHas(provider);
        var inventory=mock(com.jobos.aiprovider.service.LiveModelInventory.class);
        org.springframework.test.util.ReflectionTestUtils.setField(resolver,"inventory",inventory);
        when(inventory.get(eq(provider),anyString())).thenReturn(
            new com.jobos.aiprovider.service.LiveModelInventory.Inventory(
                List.of("gemini-3.5-flash","gemini-3.5-flash-lite"),
                com.jobos.aiprovider.service.LiveModelInventory.Status.LIVE,java.time.Instant.now(),null));
        when(inventory.allowed(eq(provider),anyString(),anyString())).thenReturn(true);
        when(inventory.failureHandler(eq(provider),anyString(),anyString())).thenReturn(f -> {});
        assertEquals(List.of("gemini:gemini-3.5-flash","gemini:gemini-3.5-flash-lite"),chain(AiTaskType.RESUME_EXTRACTION));
        verify(providerService,times(1)).decryptApiKey(provider);
        clearInvocations(inventory);
        when(providerService.isCloudEnabled(userId)).thenReturn(false);
        assertTrue(chain(AiTaskType.RESUME_EXTRACTION).isEmpty());
        verifyNoInteractions(inventory);
    }

    @Test
    void aUserWithNoEnabledProvidersGetsNoCloudModels() {
        userHas(row(ProviderType.OPENAI, false, null));
        assertTrue(chain(AiTaskType.RESUME_TAILORING).isEmpty());
    }

    @Test
    void pinnedTasksAndEmbeddingsNeverTouchTheCloud() {
        userHas(row(ProviderType.OPENAI, true, null));

        assertTrue(resolver.candidatesFor(AiCallContext.of(AiTaskType.EMBEDDING, userId), AiCapability.EMBEDDING).isEmpty());
        assertTrue(resolver.candidatesFor(AiCallContext.of(AiTaskType.RESUME_TAILORING, userId), AiCapability.EMBEDDING).isEmpty());
        verify(providerRepository, never()).findByUserIdOrderByCreatedAtAsc(any());
    }

    @Test
    void theChainIsBestModelFirstAndCappedAtTheMaximumNumberOfAttempts() {
        userHas(row(ProviderType.OPENAI, true, null), row(ProviderType.ANTHROPIC, true, null));

        assertEquals(List.of("anthropic:claude-opus-5-5", "openai:gpt-5", "anthropic:claude-sonnet-5-5", "openai:gpt-5-mini"),
                chain(AiTaskType.RESUME_TAILORING));
    }

    @Test
    void aDisabledProviderIsSkipped() {
        userHas(row(ProviderType.ANTHROPIC, false, null), row(ProviderType.OPENAI, true, null));

        assertEquals(List.of("openai:gpt-5", "openai:gpt-5-mini", "openai:gpt-5-nano"), chain(AiTaskType.RESUME_TAILORING));
    }

    @Test
    void aUsersModelOverrideReplacesThatProvidersWholeLadder() {
        userHas(row(ProviderType.OPENAI, true, "my-model"), row(ProviderType.ANTHROPIC, true, null));

        assertEquals(List.of("anthropic:claude-opus-5-5", "openai:my-model", "anthropic:claude-sonnet-5-5", "anthropic:claude-haiku-4-5-20251001"),
                chain(AiTaskType.RESUME_TAILORING));
    }

    @Test
    void aPinnedProviderIsTriedFirst() {
        UserAiProvider openai = row(ProviderType.OPENAI, true, null);
        userHas(openai, row(ProviderType.ANTHROPIC, true, null));
        when(routingRepository.findByUserIdAndTask(userId, AiTaskType.RESUME_TAILORING))
                .thenReturn(Optional.of(UserAiRouting.builder().userId(userId).task(AiTaskType.RESUME_TAILORING).providerId(openai.getId()).build()));

        assertEquals(List.of("openai:gpt-5", "openai:gpt-5-mini", "openai:gpt-5-nano"),
                chain(AiTaskType.RESUME_TAILORING));
    }

    @Test
    void exactTaskModelOverridesProviderDefaultWithoutFallback() {
        UserAiProvider openai = row(ProviderType.OPENAI, true, "provider-default");
        userHas(openai, row(ProviderType.ANTHROPIC, true, null));
        when(routingRepository.findByUserIdAndTask(userId, AiTaskType.RESUME_TAILORING))
                .thenReturn(Optional.of(UserAiRouting.builder().userId(userId)
                        .task(AiTaskType.RESUME_TAILORING).providerId(openai.getId()).modelId("custom-task-model").build()));
        var selected = chain(AiTaskType.RESUME_TAILORING);
        assertEquals("openai:custom-task-model", selected.getFirst());
        assertEquals(List.of("openai:custom-task-model"),selected);
        assertFalse(chain(AiTaskType.COVER_LETTER).contains("openai:custom-task-model"));
    }

    @Test
    void exactModelIsNotRepeatedAndCloudPrivacyStillWins() {
        UserAiProvider openai = row(ProviderType.OPENAI, true, null);
        userHas(openai);
        when(routingRepository.findByUserIdAndTask(userId, AiTaskType.RESUME_TAILORING))
                .thenReturn(Optional.of(UserAiRouting.builder().providerId(openai.getId()).modelId("gpt-5-mini").build()));
        var selected = chain(AiTaskType.RESUME_TAILORING);
        assertEquals("openai:gpt-5-mini", selected.getFirst());
        assertEquals(1, selected.stream().filter(s -> s.equals("openai:gpt-5-mini")).count());
        when(providerService.isCloudEnabled(userId)).thenReturn(false);
        assertTrue(chain(AiTaskType.RESUME_TAILORING).isEmpty());
    }

    @Test
    void aKeyThatCannotBeDecryptedSkipsOnlyThatProvider() {
        UserAiProvider anthropic = row(ProviderType.ANTHROPIC, true, null);
        userHas(anthropic, row(ProviderType.OPENAI, true, null));
        when(providerService.decryptApiKey(anthropic)).thenThrow(new SecretCipher.SecretCipherException("cannot decrypt"));

        assertEquals(List.of("openai:gpt-5", "openai:gpt-5-mini", "openai:gpt-5-nano"), chain(AiTaskType.RESUME_TAILORING));
    }

    @Test
    void eachKeyIsDecryptedOncePerCallNoMatterHowManyModelsUseIt() {
        UserAiProvider openai = row(ProviderType.OPENAI, true, null);
        userHas(openai);

        chain(AiTaskType.RESUME_TAILORING);   // three OpenAI models in the chain

        verify(providerService, times(1)).decryptApiKey(openai);
    }
}
