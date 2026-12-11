package com.jobos.aiprovider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.aiprovider.adapter.AnthropicAdapter;
import com.jobos.aiprovider.adapter.CloudHttp;
import com.jobos.aiprovider.adapter.CloudProviderFactory;
import com.jobos.aiprovider.adapter.GeminiAdapter;
import com.jobos.aiprovider.adapter.OpenAiCompatibleAdapter;
import com.jobos.aiprovider.adapter.ProviderEndpoints;
import com.jobos.aiprovider.catalog.ModelCatalog;
import com.jobos.aiprovider.config.AiCatalogProperties;
import com.jobos.aiprovider.config.AiCloudProperties;
import com.jobos.aiprovider.dto.CreateProviderRequest;
import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.aiprovider.repository.UserAiProviderRepository;
import com.jobos.aiprovider.repository.UserAiRoutingRepository;
import com.jobos.aiprovider.service.UserAiProviderService;
import com.jobos.aiprovider.service.UserProviderChainResolver;
import com.jobos.aiprovider.testsupport.InMemoryAiStore;
import com.jobos.aiprovider.testsupport.ScriptedServer;
import com.jobos.aiprovider.testsupport.ScriptedServer.Request;
import com.jobos.common.ai.AiCallContext;
import com.jobos.common.ai.AiCapability;
import com.jobos.common.ai.AiHub;
import com.jobos.common.ai.AiProvider;
import com.jobos.common.ai.AiResult;
import com.jobos.common.ai.AiRoutingProperties;
import com.jobos.common.ai.AiTaskType;
import com.jobos.common.crypto.AesGcmSecretCipher;
import com.jobos.common.metrics.MetricsService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.jobos.aiprovider.entity.ProviderType.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The whole feature, wired for real: the hub, the chain resolver, the provider service and its
 * encryption, and all three adapters - with in-memory repositories (dynamic proxies, no Mockito)
 * and a genuine HTTP server per provider standing in for OpenAI, Claude, Gemini and the rest.
 * It asserts what a user was promised: the best model for the task answers first, only the
 * providers they added are used, a failing model drops to the next lower one, and everything
 * ends at the local model.
 */
class ProviderChainEndToEndTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final InMemoryAiStore store = new InMemoryAiStore();   // the user starts with cloud use OFF
    private final UUID userId = store.userId;
    private final List<String> audit = store.audit;
    private final Map<ProviderType, ScriptedServer> servers = new EnumMap<>(ProviderType.class);
    private final RecordingMetrics metrics = new RecordingMetrics();
    private final LocalProvider local = new LocalProvider();
    private UserAiProviderService service;

    // ------------------------------------------------------------------ scaffolding

    private static String keyFor(ProviderType type) {
        return "key-" + type.name().toLowerCase() + "-abcdef123456";
    }

    interface Scenario {
        void run() throws Exception;
    }

    private void scenario(Scenario body) throws Exception {
        try {
            body.run();
        } finally {
            servers.values().forEach(ScriptedServer::close);
            servers.clear();
        }
    }

    static class RecordingMetrics extends MetricsService {
        final List<String> calls = new ArrayList<>();

        RecordingMetrics() {
            super((MeterRegistry) null);
        }

        @Override public void recordAiCall(String provider, String task, boolean success) { calls.add(provider + "/" + task + "/" + success); }
        @Override public void recordAiTokens(String provider, String task, long prompt, long completion) { }
        @Override public Timer.Sample startTimer() { return null; }
        @Override public void stopTimer(Timer.Sample sample, String name) { }
    }

    /** Stands in for Ollama: the always-available last resort. */
    static class LocalProvider implements AiProvider {
        int chatCalls = 0, jsonCalls = 0, embedCalls = 0;

        @Override public String getName() { return "ollama"; }
        @Override public Set<AiCapability> getCapabilities() { return Set.of(AiCapability.values()); }

        @Override
        public AiResult<String> chat(String systemPrompt, List<Map<String, String>> history) {
            chatCalls++;
            return AiResult.of("local-reply");
        }

        @Override
        public AiResult<JsonNode> generateJson(String systemPrompt, String userPrompt) {
            jsonCalls++;
            return AiResult.of(new ObjectMapper().createObjectNode().put("ok", "local"));
        }

        @Override
        public AiResult<float[]> embed(String text) {
            embedCalls++;
            return AiResult.of(new float[]{1f});
        }
    }

    /** Builds the real stack and has the user add the given providers - through the real service. */
    private AiHub wire(ProviderType... userProviders) throws Exception {
        AiCloudProperties props = new AiCloudProperties();
        props.setTimeoutSeconds(5);
        for (ProviderType type : ProviderType.values()) {
            ScriptedServer server = new ScriptedServer();
            servers.put(type, server);
            props.getEndpoints().put(type.name().toLowerCase(), server.baseUrl());
        }
        byte[] masterKey = new byte[32];
        new SecureRandom().nextBytes(masterKey);
        UserAiProviderRepository providerRepository = store.providerRepository();
        UserAiRoutingRepository routingRepository = store.routingRepository();
        service = new UserAiProviderService(providerRepository, routingRepository,
                new AesGcmSecretCipher(Base64.getEncoder().encodeToString(masterKey)), store.auditService(mapper),
                store.userRepository());

        CloudHttp http = new CloudHttp(mapper, props);
        ProviderEndpoints endpoints = new ProviderEndpoints(props);
        CloudProviderFactory factory = new CloudProviderFactory(List.of(
                new OpenAiCompatibleAdapter(http, endpoints, mapper),
                new AnthropicAdapter(http, endpoints, props, mapper),
                new GeminiAdapter(http, endpoints, props, mapper)));
        UserProviderChainResolver resolver = new UserProviderChainResolver(service, providerRepository,
                routingRepository, new ModelCatalog(new AiCatalogProperties()), factory);

        AiHub hub = new AiHub(List.of(local), new AiRoutingProperties(), metrics, resolver);
        Field defaultProvider = AiHub.class.getDeclaredField("defaultProviderName");
        defaultProvider.setAccessible(true);
        defaultProvider.set(hub, "ollama");

        for (ProviderType type : userProviders) {
            service.create(userId, new CreateProviderRequest(type, keyFor(type), null, true));
        }
        return hub;
    }

    // ------------------------------------------------------------------ canned provider replies

    private String openAiReply(String content) throws Exception {
        return "{\"choices\":[{\"message\":{\"content\":" + mapper.writeValueAsString(content)
                + "},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5}}";
    }

    private String anthropicReply(String text) throws Exception {
        return "{\"content\":[{\"type\":\"text\",\"text\":" + mapper.writeValueAsString(text)
                + "}],\"usage\":{\"input_tokens\":10,\"output_tokens\":5},\"stop_reason\":\"end_turn\"}";
    }

    private String geminiReply(String text) throws Exception {
        return "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":" + mapper.writeValueAsString(text)
                + "}]},\"finishReason\":\"STOP\"}],\"usageMetadata\":{\"promptTokenCount\":10,\"candidatesTokenCount\":5}}";
    }

    private static String error(String message) {
        return "{\"error\":{\"message\":\"" + message + "\"}}";
    }

    private String modelSent(ProviderType type, int requestIndex) throws Exception {
        return mapper.readTree(servers.get(type).requests.get(requestIndex).body()).get("model").asText();
    }

    private int requestsTo(ProviderType type) {
        return servers.get(type).requests.size();
    }

    private AiCallContext as(AiTaskType task) {
        return AiCallContext.of(task, userId);
    }

    // ------------------------------------------------------------------ the promises

    @Test
    void withAllThreeProvidersTheBestModelForTheTaskAnswersFirst() throws Exception {
        scenario(() -> {
            AiHub hub = wire(ANTHROPIC, OPENAI, GEMINI);
            assertTrue(service.isCloudEnabled(userId));   // adding the first provider was the opt-in
            servers.get(ANTHROPIC).respond(200, anthropicReply("{\"ok\":\"anthropic\"}"));

            JsonNode result = hub.generateJson(as(AiTaskType.RESUME_TAILORING), "SYS", "resume text");

            assertEquals("anthropic", result.get("ok").asText());
            assertEquals(1, requestsTo(ANTHROPIC));
            assertEquals("claude-opus-5-5", modelSent(ANTHROPIC, 0));
            assertEquals(0, requestsTo(OPENAI));
            assertEquals(0, requestsTo(GEMINI));
            assertEquals(0, local.jsonCalls);
            assertEquals(List.of("anthropic/RESUME_TAILORING/true"), metrics.calls);
        });
    }

    @Test
    void aLightTaskGetsAFastModelFromTheProviderBestAtIt() throws Exception {
        scenario(() -> {
            AiHub hub = wire(ANTHROPIC, OPENAI, GEMINI);
            servers.get(GEMINI).respond(200, geminiReply("{\"keywords\":[\"java\"]}"));

            JsonNode result = hub.generateJson(as(AiTaskType.ATS_KEYWORD_EXTRACTION), "SYS", "job description");

            assertEquals("java", result.get("keywords").get(0).asText());
            assertTrue(servers.get(GEMINI).requests.get(0).uri().contains("gemini-2.5-flash-lite"));
            assertEquals(0, requestsTo(ANTHROPIC));
            assertEquals(0, requestsTo(OPENAI));
        });
    }

    @Test
    void aConversationalTaskUsesABalancedModel() throws Exception {
        scenario(() -> {
            AiHub hub = wire(ANTHROPIC, OPENAI, GEMINI);
            servers.get(ANTHROPIC).respond(200, anthropicReply("here is some advice"));

            String reply = hub.chat(as(AiTaskType.CAREER_COACH), "SYS", List.of(Map.of("role", "user", "content", "help")));

            assertEquals("here is some advice", reply);
            assertEquals("claude-sonnet-5-5", modelSent(ANTHROPIC, 0));
        });
    }

    @Test
    void whenTheBestModelFailsTheNextBestAnswers() throws Exception {
        scenario(() -> {
            AiHub hub = wire(ANTHROPIC, OPENAI, GEMINI);
            servers.get(ANTHROPIC).respond(529, error("overloaded"));
            servers.get(OPENAI).respond(200, openAiReply("{\"ok\":\"openai\"}"));

            JsonNode result = hub.generateJson(as(AiTaskType.RESUME_TAILORING), "SYS", "resume text");

            assertEquals("openai", result.get("ok").asText());
            assertEquals(1, requestsTo(ANTHROPIC));
            assertEquals("gpt-5", modelSent(OPENAI, 0));
            assertEquals(List.of("anthropic/RESUME_TAILORING/false", "openai/RESUME_TAILORING/true"), metrics.calls);
        });
    }

    @Test
    void aBadKeyAbandonsThatProviderEntirelyInsteadOfTryingItsLowerModels() throws Exception {
        scenario(() -> {
            AiHub hub = wire(ANTHROPIC, OPENAI, GEMINI);
            servers.get(ANTHROPIC).respond(401, error("invalid x-api-key"));
            servers.get(OPENAI).respond(500, error("down"));
            servers.get(GEMINI).respond(500, error("down"));

            JsonNode result = hub.generateJson(as(AiTaskType.RESUME_TAILORING), "SYS", "resume text");

            assertEquals("local", result.get("ok").asText());
            assertEquals(1, requestsTo(ANTHROPIC));   // its balanced model was in the chain but is never tried
            assertEquals(1, requestsTo(OPENAI));
            assertEquals(1, requestsTo(GEMINI));
            assertEquals(1, local.jsonCalls);
        });
    }

    @Test
    void aMissingModelFallsToTheLowerTierOfTheSameProvider() throws Exception {
        scenario(() -> {
            AiHub hub = wire(OPENAI);
            servers.get(OPENAI).respond(404, error("model not found"));
            servers.get(OPENAI).respond(200, openAiReply("{\"ok\":\"openai\"}"));

            JsonNode result = hub.generateJson(as(AiTaskType.RESUME_TAILORING), "SYS", "resume text");

            assertEquals("openai", result.get("ok").asText());
            assertEquals(2, requestsTo(OPENAI));
            assertEquals("gpt-5", modelSent(OPENAI, 0));
            assertEquals("gpt-5-mini", modelSent(OPENAI, 1));
        });
    }

    @Test
    void onlyTheProvidersTheUserAddedAreEverCalled() throws Exception {
        scenario(() -> {
            AiHub hub = wire(GEMINI);
            servers.get(GEMINI).respond(200, geminiReply("{\"ok\":\"gemini\"}"));

            JsonNode result = hub.generateJson(as(AiTaskType.RESUME_TAILORING), "SYS", "resume text");

            assertEquals("gemini", result.get("ok").asText());
            assertTrue(servers.get(GEMINI).requests.get(0).uri().contains("gemini-2.5-pro"));
            assertEquals(0, requestsTo(ANTHROPIC));
            assertEquals(0, requestsTo(OPENAI));
        });
    }

    @Test
    void ifEveryCloudModelFailsTheLocalModelStillAnswers() throws Exception {
        scenario(() -> {
            AiHub hub = wire(ANTHROPIC, OPENAI, GEMINI);   // nothing scripted: every provider answers 500

            JsonNode result = hub.generateJson(as(AiTaskType.RESUME_TAILORING), "SYS", "resume text");

            assertEquals("local", result.get("ok").asText());
            assertEquals(1, local.jsonCalls);
            assertEquals(4L, metrics.calls.stream().filter(c -> c.endsWith("/false")).count());   // the four cloud attempts
        });
    }

    @Test
    void switchingCloudUseOffSendsNothingToAnyProviderEvenWithKeysStored() throws Exception {
        scenario(() -> {
            AiHub hub = wire(ANTHROPIC, OPENAI);
            service.setCloudEnabled(userId, false);

            JsonNode result = hub.generateJson(as(AiTaskType.RESUME_TAILORING), "SYS", "resume text");

            assertEquals("local", result.get("ok").asText());
            for (ProviderType type : ProviderType.values()) {
                assertEquals(0, requestsTo(type));
            }
        });
    }

    @Test
    void embeddingsNeverLeaveTheLocalModel() throws Exception {
        scenario(() -> {
            AiHub hub = wire(ANTHROPIC, OPENAI, GEMINI);

            float[] vector = hub.embed(as(AiTaskType.EMBEDDING), "resume text");

            assertEquals(1f, vector[0]);
            assertEquals(1, local.embedCalls);
            for (ProviderType type : ProviderType.values()) {
                assertEquals(0, requestsTo(type));
            }
        });
    }

    @Test
    void aKeyIsOnlyEverSentInItsOwnHeaderAndNeverAppearsInABodyOrTheAuditTrail() throws Exception {
        scenario(() -> {
            AiHub hub = wire(ANTHROPIC, OPENAI);
            servers.get(ANTHROPIC).respond(529, error("overloaded"));
            servers.get(OPENAI).respond(200, openAiReply("{\"ok\":\"openai\"}"));
            hub.generateJson(as(AiTaskType.RESUME_TAILORING), "SYS", "resume text");

            Request toAnthropic = servers.get(ANTHROPIC).requests.get(0);
            Request toOpenAi = servers.get(OPENAI).requests.get(0);
            assertEquals(keyFor(ANTHROPIC), toAnthropic.headers().get("x-api-key"));
            assertEquals("Bearer " + keyFor(OPENAI), toOpenAi.headers().get("authorization"));
            assertFalse(toAnthropic.body().contains(keyFor(ANTHROPIC)));
            assertFalse(toOpenAi.body().contains(keyFor(OPENAI)));
            assertFalse(toAnthropic.uri().contains(keyFor(ANTHROPIC)));
            // Each provider only ever saw its own key.
            assertNull(toAnthropic.headers().get("authorization"));
            assertNotEquals(keyFor(OPENAI), toAnthropic.headers().get("x-api-key"));
            for (String entry : audit) {
                for (ProviderType type : ProviderType.values()) {
                    assertFalse(entry.contains(keyFor(type)));
                }
            }
        });
    }
}
