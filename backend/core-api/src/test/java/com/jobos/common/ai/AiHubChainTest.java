package com.jobos.common.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.common.metrics.MetricsService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * How the hub walks the chain of the user's cloud models and then the local provider. No
 * Mockito: the providers are scripted fakes and metrics are recorded by a small subclass.
 */
class AiHubChainTest {

    private static final AiCallContext COACH = AiCallContext.of(AiTaskType.CAREER_COACH, UUID.randomUUID());

    static class RecordingMetrics extends MetricsService {
        final List<String> calls = new ArrayList<>();

        RecordingMetrics() {
            super((MeterRegistry) null);
        }

        @Override public void recordAiCall(String provider, String task, boolean success) { calls.add(provider + "/" + success); }
        @Override public void recordAiTokens(String provider, String task, long prompt, long completion) { }
        @Override public Timer.Sample startTimer() { return null; }
        @Override public void stopTimer(Timer.Sample sample, String name) { }
    }

    /** A provider with scripted behaviour: a null failure supplier means "succeed". */
    static class Scripted implements AiProvider {
        final String name;
        final Supplier<RuntimeException> failure;
        int calls = 0;

        Scripted(String name, Supplier<RuntimeException> failure) {
            this.name = name;
            this.failure = failure;
        }

        @Override public String getName() { return name; }
        @Override public Set<AiCapability> getCapabilities() { return Set.of(AiCapability.values()); }

        @Override
        public AiResult<String> chat(String systemPrompt, List<Map<String, String>> history) {
            calls++;
            if (failure != null) throw failure.get();
            return AiResult.of(name + "-reply");
        }

        @Override public AiResult<JsonNode> generateJson(String systemPrompt, String userPrompt) { throw new UnsupportedOperationException(); }

        @Override
        public AiResult<float[]> embed(String text) {
            calls++;
            if (failure != null) throw failure.get();
            return AiResult.of(new float[]{5f});
        }
    }

    /** What a bad key / exhausted quota / unreachable provider looks like. */
    static class ProviderWide extends AiProvider.AiProviderException {
        ProviderWide(String message) {
            super(message);
        }

        @Override
        public boolean isProviderWide() {
            return true;
        }
    }

    private static RuntimeException modelProblem(String message) {
        return new AiProvider.AiProviderException(message);
    }

    private final RecordingMetrics metrics = new RecordingMetrics();

    private AiHub hub(UserProviderChain chain, AiProvider local) throws Exception {
        AiHub hub = new AiHub(List.of(local), new AiRoutingProperties(), metrics, chain);
        Field defaultProvider = AiHub.class.getDeclaredField("defaultProviderName");
        defaultProvider.setAccessible(true);
        defaultProvider.set(hub, local.getName());
        return hub;
    }

    @Test
    void cloudModelsAreTriedBeforeTheLocalProviderAndTheFirstSuccessWins() throws Exception {
        Scripted best = new Scripted("anthropic", null);
        Scripted local = new Scripted("local", null);

        assertEquals("anthropic-reply", hub((ctx, cap) -> List.of(best), local).chat(COACH, "sys", List.of()));

        assertEquals(0, local.calls);
        assertEquals(List.of("anthropic/true"), metrics.calls);
    }

    @Test
    void aFailingBestModelFallsToTheNextLowerOneOnTheSameProvider() throws Exception {
        Scripted flagship = new Scripted("anthropic", () -> modelProblem("model not available"));
        Scripted balanced = new Scripted("anthropic", null);

        String reply = hub((ctx, cap) -> List.of(flagship, balanced), new Scripted("local", null)).chat(COACH, "sys", List.of());

        assertEquals("anthropic-reply", reply);
        assertEquals(1, flagship.calls);
        assertEquals(1, balanced.calls);
        assertEquals(List.of("anthropic/false", "anthropic/true"), metrics.calls);
    }

    @Test
    void aProviderWideFailureSkipsThatProvidersRemainingModels() throws Exception {
        Scripted anthropicBest = new Scripted("anthropic", () -> new ProviderWide("bad key"));
        Scripted anthropicLower = new Scripted("anthropic", null);
        Scripted openai = new Scripted("openai", null);

        String reply = hub((ctx, cap) -> List.of(anthropicBest, anthropicLower, openai), new Scripted("local", null))
                .chat(COACH, "sys", List.of());

        assertEquals("openai-reply", reply);
        assertEquals(0, anthropicLower.calls);   // a lower tier of a dead provider would only fail the same way
    }

    @Test
    void aModelLevelFailureDoesNotCondemnTheProvider() throws Exception {
        Scripted anthropicBest = new Scripted("anthropic", () -> modelProblem("this model is overloaded"));
        Scripted anthropicLower = new Scripted("anthropic", null);

        String reply = hub((ctx, cap) -> List.of(anthropicBest, anthropicLower), new Scripted("local", null))
                .chat(COACH, "sys", List.of());

        assertEquals("anthropic-reply", reply);
        assertEquals(1, anthropicLower.calls);
    }

    @Test
    void whenEveryCloudModelFailsTheLocalProviderStillAnswers() throws Exception {
        Scripted a = new Scripted("anthropic", () -> modelProblem("boom"));
        Scripted b = new Scripted("openai", () -> modelProblem("boom"));

        assertEquals("local-reply", hub((ctx, cap) -> List.of(a, b), new Scripted("local", null)).chat(COACH, "sys", List.of()));
    }

    @Test
    void ifEverythingFailsTheLastFailureIsThrownWithEveryEarlierOneAttached() throws Exception {
        Scripted a = new Scripted("anthropic", () -> modelProblem("first"));
        Scripted b = new Scripted("openai", () -> modelProblem("second"));
        Scripted local = new Scripted("local", () -> modelProblem("third"));

        AiProvider.AiProviderException thrown = assertThrows(AiProvider.AiProviderException.class,
                () -> hub((ctx, cap) -> List.of(a, b), local).chat(COACH, "sys", List.of()));

        assertEquals("third", thrown.getMessage());
        assertEquals(2, thrown.getSuppressed().length);
        assertEquals("first", thrown.getSuppressed()[0].getMessage());
        assertEquals("second", thrown.getSuppressed()[1].getMessage());
    }

    @Test
    void embeddingsNeverConsultTheUsersCloudChain() throws Exception {
        AtomicInteger consulted = new AtomicInteger();
        UserProviderChain chain = (ctx, cap) -> {
            consulted.incrementAndGet();
            return List.of(new Scripted("anthropic", null));
        };

        float[] vector = hub(chain, new Scripted("local", null)).embed(AiCallContext.of(AiTaskType.EMBEDDING, UUID.randomUUID()), "text");

        assertEquals(5f, vector[0]);
        assertEquals(0, consulted.get());
    }

    @Test
    void aBrokenCloudChainNeverBreaksTheCall() throws Exception {
        UserProviderChain broken = (ctx, cap) -> { throw new IllegalStateException("database is down"); };

        assertEquals("local-reply", hub(broken, new Scripted("local", null)).chat(COACH, "sys", List.of()));
    }

    @Test
    void withNoCloudModelsAtAllTheLocalProviderIsUsedExactlyAsBefore() throws Exception {
        Scripted local = new Scripted("local", null);

        assertEquals("local-reply", hub((ctx, cap) -> List.of(), local).chat(COACH, "sys", List.of()));
        assertEquals(1, local.calls);
    }
}
