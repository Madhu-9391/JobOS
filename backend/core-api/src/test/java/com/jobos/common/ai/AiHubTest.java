package com.jobos.common.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.common.metrics.MetricsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiHubTest {

    private static final UUID USER = UUID.randomUUID();

    /** Minimal configurable provider - exercises routing/fallback without any real backend. */
    static class FakeProvider implements AiProvider {
        private final String name;
        private final Set<AiCapability> capabilities;
        private final boolean failing;
        private final AiUsage usage;
        int chatCalls = 0;

        FakeProvider(String name, Set<AiCapability> capabilities, boolean failing, AiUsage usage) {
            this.name = name;
            this.capabilities = capabilities;
            this.failing = failing;
            this.usage = usage;
        }

        static FakeProvider healthy(String name) {
            return new FakeProvider(name, Set.of(AiCapability.values()), false, AiUsage.NONE);
        }

        static FakeProvider failing(String name) {
            return new FakeProvider(name, Set.of(AiCapability.values()), true, AiUsage.NONE);
        }

        @Override public String getName() { return name; }
        @Override public Set<AiCapability> getCapabilities() { return capabilities; }

        @Override
        public AiResult<String> chat(String systemPrompt, List<Map<String, String>> history) {
            chatCalls++;
            if (failing) throw new AiProviderException(name + " is down");
            return new AiResult<>(name + "-reply", usage);
        }

        @Override
        public AiResult<JsonNode> generateJson(String systemPrompt, String userPrompt) {
            if (failing) throw new AiProviderException(name + " is down");
            return AiResult.of(new ObjectMapper().createObjectNode().put("provider", name));
        }

        /** The vector's single value is the provider name's length, so tests can tell providers apart. */
        @Override
        public AiResult<float[]> embed(String text) {
            if (failing) throw new AiProviderException(name + " is down");
            return AiResult.of(new float[]{name.length()});
        }
    }

    private MetricsService metrics;
    private AiRoutingProperties routing;
    private UserProviderChain userChain;

    @BeforeEach
    void setUp() {
        metrics = mock(MetricsService.class);
        routing = new AiRoutingProperties();
        userChain = (ctx, capability) -> List.of();   // no cloud providers unless a test says otherwise
    }

    private AiHub hubWith(AiProvider... providers) {
        AiHub hub = new AiHub(List.of(providers), routing, metrics, userChain);
        ReflectionTestUtils.setField(hub, "defaultProviderName", "alpha");
        return hub;
    }

    private static AiCallContext ctx(AiTaskType task) {
        return AiCallContext.of(task, USER);
    }

    @Test
    void contextRequiresAUser() {
        assertThrows(NullPointerException.class, () -> AiCallContext.of(AiTaskType.CAREER_COACH, null));
        assertThrows(NullPointerException.class, () -> AiCallContext.of(null, USER));
    }

    @Test
    void routesToDefaultProviderWhenNoRoutingConfigured() {
        AiHub hub = hubWith(FakeProvider.healthy("alpha"), FakeProvider.healthy("beta"));

        assertEquals("alpha-reply", hub.chat(ctx(AiTaskType.CAREER_COACH), "sys", List.of()));
        verify(metrics).recordAiCall("alpha", "CAREER_COACH", true);
        verify(metrics, never()).recordAiTokens(anyString(), anyString(), anyLong(), anyLong());
    }

    @Test
    void routesTaskToItsConfiguredProvider() {
        routing.getTasks().put("career_coach", "beta");
        AiHub hub = hubWith(FakeProvider.healthy("alpha"), FakeProvider.healthy("beta"));

        assertEquals("beta-reply", hub.chat(ctx(AiTaskType.CAREER_COACH), "sys", List.of()));
        // A task with no override still goes to the default provider.
        assertEquals("alpha", hub.generateJson(ctx(AiTaskType.COVER_LETTER), "sys", "user").get("provider").asText());
    }

    @Test
    void fallsBackToDefaultWhenConfiguredProviderIsNotRegistered() {
        routing.getTasks().put("resume_tailoring", "ghost");
        AiHub hub = hubWith(FakeProvider.healthy("alpha"));

        assertEquals("alpha", hub.generateJson(ctx(AiTaskType.RESUME_TAILORING), "sys", "user").get("provider").asText());
    }

    @Test
    void throwsWhenNoProviderSupportsTheRequiredCapability() {
        AiProvider chatOnly = new FakeProvider("alpha", Set.of(AiCapability.CHAT), false, AiUsage.NONE);
        AiHub hub = hubWith(chatOnly);

        assertThrows(AiProvider.AiProviderException.class, () -> hub.embed(ctx(AiTaskType.EMBEDDING), "text"));
    }

    @Test
    void retriesOnConfiguredFallbackWhenPrimaryFailsAtRuntime() {
        routing.getFallbacks().put("career_coach", "beta");
        AiHub hub = hubWith(FakeProvider.failing("alpha"), FakeProvider.healthy("beta"));

        assertEquals("beta-reply", hub.chat(ctx(AiTaskType.CAREER_COACH), "sys", List.of()));
        verify(metrics).recordAiCall("alpha", "CAREER_COACH", false);
        verify(metrics).recordAiCall("beta", "CAREER_COACH", true);
    }

    @Test
    void propagatesFailureWhenNoFallbackConfigured() {
        AiHub hub = hubWith(FakeProvider.failing("alpha"), FakeProvider.healthy("beta"));

        assertThrows(AiProvider.AiProviderException.class, () -> hub.chat(ctx(AiTaskType.CAREER_COACH), "sys", List.of()));
        verify(metrics).recordAiCall("alpha", "CAREER_COACH", false);
        verify(metrics, never()).recordAiCall(eq("beta"), anyString(), anyBoolean());
    }

    @Test
    void doesNotRetryOnTheSameProviderWhenFallbackEqualsPrimary() {
        routing.getFallbacks().put("career_coach", "alpha");
        FakeProvider alpha = FakeProvider.failing("alpha");
        AiHub hub = hubWith(alpha);

        assertThrows(AiProvider.AiProviderException.class, () -> hub.chat(ctx(AiTaskType.CAREER_COACH), "sys", List.of()));
        assertEquals(1, alpha.chatCalls);
    }

    @Test
    void ignoresFallbackThatLacksTheRequiredCapability() {
        routing.getFallbacks().put("career_coach", "beta");
        FakeProvider embeddingOnly = new FakeProvider("beta", Set.of(AiCapability.EMBEDDING), false, AiUsage.NONE);
        AiHub hub = hubWith(FakeProvider.failing("alpha"), embeddingOnly);

        assertThrows(AiProvider.AiProviderException.class, () -> hub.chat(ctx(AiTaskType.CAREER_COACH), "sys", List.of()));
        assertEquals(0, embeddingOnly.chatCalls);
    }

    @Test
    void keepsBothFailuresWhenFallbackAlsoFails() {
        routing.getFallbacks().put("career_coach", "beta");
        AiHub hub = hubWith(FakeProvider.failing("alpha"), FakeProvider.failing("beta"));

        AiProvider.AiProviderException thrown = assertThrows(AiProvider.AiProviderException.class,
                () -> hub.chat(ctx(AiTaskType.CAREER_COACH), "sys", List.of()));

        assertEquals("beta is down", thrown.getMessage());
        assertEquals(1, thrown.getSuppressed().length);
        assertEquals("alpha is down", thrown.getSuppressed()[0].getMessage());
    }

    @Test
    void embeddingTaskIgnoresRoutingConfig() {
        routing.getTasks().put("embedding", "beta");
        AiHub hub = hubWith(FakeProvider.healthy("alpha"), FakeProvider.healthy("beta"));

        // "alpha".length() == 5, "beta".length() == 4: the default provider handled it.
        assertEquals(5f, hub.embed(ctx(AiTaskType.EMBEDDING), "text")[0]);
    }

    @Test
    void embeddingTaskNeverFallsBackToAnotherProvider() {
        routing.getFallbacks().put("embedding", "beta");
        AiHub hub = hubWith(FakeProvider.failing("alpha"), FakeProvider.healthy("beta"));

        assertThrows(AiProvider.AiProviderException.class, () -> hub.embed(ctx(AiTaskType.EMBEDDING), "text"));
        verify(metrics, never()).recordAiCall(eq("beta"), anyString(), anyBoolean());
    }

    @Test
    void recordsTokenUsageReportedByTheProvider() {
        AiProvider metered = new FakeProvider("alpha", Set.of(AiCapability.values()), false, new AiUsage(10, 5));
        AiHub hub = hubWith(metered);

        hub.chat(ctx(AiTaskType.CAREER_COACH), "sys", List.of());

        verify(metrics).recordAiTokens("alpha", "CAREER_COACH", 10L, 5L);
    }
}
