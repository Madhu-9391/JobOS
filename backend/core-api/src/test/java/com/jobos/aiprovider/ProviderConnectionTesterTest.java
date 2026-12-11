package com.jobos.aiprovider;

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
import com.jobos.aiprovider.dto.TestResultResponse;
import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.aiprovider.entity.UserAiProvider;
import com.jobos.aiprovider.entity.UserAiProvider.TestStatus;
import com.jobos.aiprovider.service.ProviderConnectionTester;
import com.jobos.aiprovider.service.UserAiProviderService;
import com.jobos.aiprovider.testsupport.InMemoryAiStore;
import com.jobos.aiprovider.testsupport.InMemoryRateLimiter;
import com.jobos.aiprovider.testsupport.ScriptedServer;
import com.jobos.common.exception.AuthException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The connection test, against a real HTTP server standing in for the provider. */
class ProviderConnectionTesterTest {

    private static final String KEY = "sk-live-abcdef1234567890";
    private static final String OPENAI_OK = "{\"choices\":[{\"message\":{\"content\":\"OK\"},\"finish_reason\":\"stop\"}]}";
    private static final String ANTHROPIC_OK = "{\"content\":[{\"type\":\"text\",\"text\":\"OK\"}],\"stop_reason\":\"end_turn\"}";
    private static final String GEMINI_OK = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"OK\"}]},\"finishReason\":\"STOP\"}]}";

    private final ObjectMapper mapper = new ObjectMapper();
    private final InMemoryAiStore store = new InMemoryAiStore();
    private final InMemoryRateLimiter limiter = new InMemoryRateLimiter();
    private UserAiProviderService service;
    private ProviderConnectionTester tester;

    /** One server answers for every provider type; each test only exercises a provider or two. */
    private ScriptedServer start() throws Exception {
        ScriptedServer server = new ScriptedServer();
        AiCloudProperties props = new AiCloudProperties();
        props.setTimeoutSeconds(5);
        for (ProviderType type : ProviderType.values()) {
            props.getEndpoints().put(type.name().toLowerCase(), server.baseUrl());
        }
        CloudHttp http = new CloudHttp(mapper, props);
        ProviderEndpoints endpoints = new ProviderEndpoints(props);
        service = store.service(InMemoryAiStore.newCipher(), mapper);
        tester = new ProviderConnectionTester(service, new ModelCatalog(new AiCatalogProperties()),
                new CloudProviderFactory(List.of(new OpenAiCompatibleAdapter(http, endpoints, mapper),
                        new AnthropicAdapter(http, endpoints, props, mapper), new GeminiAdapter(http, endpoints, props, mapper))),
                limiter);
        return server;
    }

    private UUID add(ProviderType type, String model) {
        return service.create(store.userId, new CreateProviderRequest(type, KEY, model, true)).id();
    }

    @Test
    void aWorkingKeyIsReportedOkOnTheCheapestModelAndTheResultIsRemembered() throws Exception {
        try (ScriptedServer server = start()) {
            UUID id = add(ProviderType.OPENAI, null);
            server.respond(200, OPENAI_OK);

            TestResultResponse result = tester.test(store.userId, id);

            assertEquals(TestStatus.OK, result.status());
            assertEquals("gpt-5-nano", result.model());
            assertEquals("gpt-5-nano", mapper.readTree(server.requests.get(0).body()).get("model").asText());
            UserAiProvider stored = store.providers.get(0);
            assertEquals(TestStatus.OK, stored.getLastTestStatus());
            assertNotNull(stored.getLastTestedAt());
            assertTrue(store.audit.stream().anyMatch(e -> e.startsWith("AI_PROVIDER_TESTED") && e.contains("OK")));
        }
    }

    @Test
    void liveTestSkipsRetiredModelAndRecordsActualWorkingModel() throws Exception {
        try (ScriptedServer server = start()) {
            var props = new AiCloudProperties();
            props.getEndpoints().put("gemini",server.baseUrl());
            var inventory = new com.jobos.aiprovider.service.LiveModelInventory(new ProviderEndpoints(props),mapper);
            org.springframework.test.util.ReflectionTestUtils.setField(tester,"inventory",inventory);
            UUID id = add(ProviderType.GEMINI, null);
            server.respond(200, """
                {"models":[{"name":"models/gemini-3.5-flash-lite","supportedGenerationMethods":["generateContent"]},
                {"name":"models/gemini-3.4-flash-lite","supportedGenerationMethods":["generateContent"]}]}
                """);
            server.respond(404,"{\"error\":{\"message\":\"Retired model\"}}");
            server.respond(200,GEMINI_OK);
            TestResultResponse result=tester.test(store.userId,id);
            assertEquals(TestStatus.OK,result.status());
            assertEquals("gemini-3.4-flash-lite",result.model());
            assertTrue(server.requests.get(0).uri().startsWith("/v1beta/models"));
            assertTrue(server.requests.get(1).uri().contains("gemini-3.5-flash-lite"));
            assertTrue(server.requests.get(2).uri().contains("gemini-3.4-flash-lite"));
            assertEquals(TestStatus.OK,store.providers.getFirst().getLastTestStatus());
            server.respond(200,GEMINI_OK);
            assertEquals("gemini-3.4-flash-lite",tester.test(store.userId,id).model());
            assertEquals(4,server.requests.size());
        }
    }

    @Test
    void aModelTheUserSetIsWhatGetsTested() throws Exception {
        try (ScriptedServer server = start()) {
            UUID id = add(ProviderType.OPENAI, "my-model");
            server.respond(200, OPENAI_OK);

            TestResultResponse result = tester.test(store.userId, id);

            assertEquals("my-model", result.model());
            assertEquals("my-model", mapper.readTree(server.requests.get(0).body()).get("model").asText());
        }
    }

    @Test
    void aRejectedKeyIsReportedAsFailedWithAMessageSafeToShow() throws Exception {
        try (ScriptedServer server = start()) {
            UUID id = add(ProviderType.OPENAI, null);
            server.respond(401, "{\"error\":{\"message\":\"Incorrect API key provided: " + KEY + ".\"}}");

            TestResultResponse result = tester.test(store.userId, id);

            assertEquals(TestStatus.FAILED, result.status());
            assertTrue(result.message().contains("HTTP 401"));
            assertFalse(result.message().contains(KEY));
            assertEquals(TestStatus.FAILED, store.providers.get(0).getLastTestStatus());
        }
    }

    @Test
    void aTestStillWorksWhenCloudUseIsSwitchedOff() throws Exception {
        try (ScriptedServer server = start()) {
            UUID id = add(ProviderType.OPENAI, null);
            service.setCloudEnabled(store.userId, false);
            server.respond(200, OPENAI_OK);

            assertEquals(TestStatus.OK, tester.test(store.userId, id).status());
        }
    }

    @Test
    void eachProviderFamilyIsTestedThroughItsOwnAdapter() throws Exception {
        try (ScriptedServer server = start()) {
            UUID openai = add(ProviderType.OPENAI, null);
            UUID anthropic = add(ProviderType.ANTHROPIC, null);
            UUID gemini = add(ProviderType.GEMINI, null);

            server.respond(200, OPENAI_OK);
            assertEquals(TestStatus.OK, tester.test(store.userId, openai).status());
            server.respond(200, ANTHROPIC_OK);
            assertEquals(TestStatus.OK, tester.test(store.userId, anthropic).status());
            server.respond(200, GEMINI_OK);
            assertEquals(TestStatus.OK, tester.test(store.userId, gemini).status());

            assertEquals("/chat/completions", server.requests.get(0).uri());
            assertEquals("/v1/messages", server.requests.get(1).uri());
            assertTrue(server.requests.get(2).uri().contains("gemini-2.5-flash-lite:generateContent"));
        }
    }

    @Test
    void testsAreRateLimitedPerUserBeforeAnyMoreTokensAreSpent() throws Exception {
        try (ScriptedServer server = start()) {
            UUID id = add(ProviderType.OPENAI, null);
            for (int i = 0; i < ProviderConnectionTester.MAX_TESTS_PER_WINDOW; i++) {
                server.respond(200, OPENAI_OK);
                assertEquals(TestStatus.OK, tester.test(store.userId, id).status());
            }

            AuthException blocked = assertThrows(AuthException.class, () -> tester.test(store.userId, id));

            assertEquals("TOO_MANY_ATTEMPTS", blocked.getErrorCode());
            assertEquals(ProviderConnectionTester.MAX_TESTS_PER_WINDOW, server.requests.size());   // the 11th never reached the provider
        }
    }

    @Test
    void anotherUsersProviderIsNotFoundAndNothingIsSent() throws Exception {
        try (ScriptedServer server = start()) {
            UUID id = add(ProviderType.OPENAI, null);

            AuthException ex = assertThrows(AuthException.class, () -> tester.test(UUID.randomUUID(), id));

            assertEquals("PROVIDER_NOT_FOUND", ex.getErrorCode());
            assertEquals(0, server.requests.size());
        }
    }

    @Test
    void anUnreadableStoredKeyIsReportedAsFailedWithoutContactingTheProvider() throws Exception {
        try (ScriptedServer server = start()) {
            UUID id = add(ProviderType.OPENAI, null);
            store.providers.get(0).setEncryptedApiKey(new byte[40]);   // corrupted ciphertext

            TestResultResponse result = tester.test(store.userId, id);

            assertEquals(TestStatus.FAILED, result.status());
            assertTrue(result.message().contains("re-enter"));
            assertEquals(0, server.requests.size());
        }
    }
}
