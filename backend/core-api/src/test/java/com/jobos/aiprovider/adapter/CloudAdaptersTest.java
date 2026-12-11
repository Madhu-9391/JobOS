package com.jobos.aiprovider.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.aiprovider.adapter.CloudProviderException.Kind;
import com.jobos.aiprovider.config.AiCloudProperties;
import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.common.ai.AiCapability;
import com.jobos.common.ai.AiProvider;
import com.jobos.common.ai.AiResult;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs each adapter against a real HTTP server on localhost and inspects what actually goes over
 * the wire - headers, paths, bodies - plus how failures, slowness and redirects are handled.
 */
class CloudAdaptersTest {

    private static final String KEY = "sk-test-1234567890abcdef";
    private final ObjectMapper mapper = new ObjectMapper();

    record Captured(String method, String uri, Map<String, String> headers, String body) {
    }

    static final class FakeServer implements AutoCloseable {
        private final HttpServer server;
        final List<Captured> requests = new CopyOnWriteArrayList<>();
        volatile int status = 200;
        volatile String body = "{}";
        volatile long delayMillis = 0;
        volatile String redirectTo = null;

        FakeServer() throws IOException {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", exchange -> {
                Map<String, String> headers = new HashMap<>();
                exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), v.get(0)));
                String requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                requests.add(new Captured(exchange.getRequestMethod(), exchange.getRequestURI().toString(), headers, requestBody));
                if (delayMillis > 0) {
                    try {
                        Thread.sleep(delayMillis);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                }
                if (redirectTo != null) {
                    exchange.getResponseHeaders().add("Location", redirectTo);
                    exchange.sendResponseHeaders(302, -1);
                    exchange.close();
                    return;
                }
                byte[] out = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, out.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(out);
                }
            });
            server.start();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        Captured last() {
            return requests.get(requests.size() - 1);
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    private AiCloudProperties props(FakeServer s, ProviderType... types) {
        AiCloudProperties p = new AiCloudProperties();
        for (ProviderType t : types) {
            p.getEndpoints().put(t.name().toLowerCase(), s.baseUrl());
        }
        p.setTimeoutSeconds(5);
        return p;
    }

    private OpenAiCompatibleAdapter openAi(AiCloudProperties p) {
        return new OpenAiCompatibleAdapter(new CloudHttp(mapper, p), new ProviderEndpoints(p), mapper);
    }

    private AnthropicAdapter anthropic(AiCloudProperties p) {
        return new AnthropicAdapter(new CloudHttp(mapper, p), new ProviderEndpoints(p), p, mapper);
    }

    private GeminiAdapter gemini(AiCloudProperties p) {
        return new GeminiAdapter(new CloudHttp(mapper, p), new ProviderEndpoints(p), p, mapper);
    }

    private String openAiReply(String content, String finishReason) throws Exception {
        return "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":" + mapper.writeValueAsString(content)
                + "},\"finish_reason\":\"" + finishReason + "\"}],\"usage\":{\"prompt_tokens\":11,\"completion_tokens\":7}}";
    }

    private static final String ANTHROPIC_REPLY =
            "{\"content\":[{\"type\":\"text\",\"text\":\"he\"},{\"type\":\"text\",\"text\":\"llo\"}],"
                    + "\"usage\":{\"input_tokens\":5,\"output_tokens\":3},\"stop_reason\":\"end_turn\"}";

    private static final String GEMINI_REPLY =
            "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"hi\"}]},\"finishReason\":\"STOP\"}],"
                    + "\"usageMetadata\":{\"promptTokenCount\":4,\"candidatesTokenCount\":2,\"thoughtsTokenCount\":10}}";

    private static List<Map<String, String>> history(String... roleContentPairs) {
        List<Map<String, String>> list = new java.util.ArrayList<>();
        for (int i = 0; i < roleContentPairs.length; i += 2) {
            list.add(Map.of("role", roleContentPairs[i], "content", roleContentPairs[i + 1]));
        }
        return list;
    }

    // ------------------------------------------------------------------ OpenAI-compatible

    @Test
    void openAiChatBuildsABearerRequestAndMapsUsage() throws Exception {
        try (FakeServer s = new FakeServer()) {
            s.body = openAiReply("hello", "stop");
            AiResult<String> r = openAi(props(s, ProviderType.OPENAI)).chat(
                    new ProviderCall(ProviderType.OPENAI, KEY, "gpt-test"), "SYS", history("user", "hi"));

            assertEquals("hello", r.value());
            assertEquals(11L, r.usage().promptTokens());
            assertEquals(7L, r.usage().completionTokens());
            Captured c = s.last();
            assertEquals("POST", c.method());
            assertEquals("/chat/completions", c.uri());
            assertEquals("Bearer " + KEY, c.headers().get("authorization"));
            JsonNode body = mapper.readTree(c.body());
            assertEquals("gpt-test", body.get("model").asText());
            assertEquals(2, body.get("messages").size());
            assertEquals("system", body.get("messages").get(0).get("role").asText());
            assertEquals("SYS", body.get("messages").get(0).get("content").asText());
            assertFalse(body.has("response_format"));
        }
    }

    @Test
    void openAiJsonModeIsRequestedOnlyWhereSupportedButThePromptAlwaysAsksForJson() throws Exception {
        try (FakeServer s = new FakeServer()) {
            s.body = openAiReply("{\"ok\":true}", "stop");
            AiCloudProperties p = props(s, ProviderType.OPENAI, ProviderType.OPENROUTER);
            OpenAiCompatibleAdapter adapter = openAi(p);

            adapter.generateJson(new ProviderCall(ProviderType.OPENAI, KEY, "m"), "SYS", "user text");
            JsonNode first = mapper.readTree(s.last().body());
            assertEquals("json_object", first.get("response_format").get("type").asText());
            assertTrue(first.get("messages").get(0).get("content").asText().contains("JSON"));
            assertEquals("user text", first.get("messages").get(1).get("content").asText());

            adapter.generateJson(new ProviderCall(ProviderType.OPENROUTER, KEY, "vendor/model:free"), "SYS", "u");
            JsonNode second = mapper.readTree(s.last().body());
            assertFalse(second.has("response_format"));
            assertTrue(second.get("messages").get(0).get("content").asText().contains("JSON"));
        }
    }

    @Test
    void jsonWrappedInFencesOrProseIsStillParsed() throws Exception {
        try (FakeServer s = new FakeServer()) {
            AiCloudProperties p = props(s, ProviderType.OPENAI);
            OpenAiCompatibleAdapter adapter = openAi(p);
            ProviderCall call = new ProviderCall(ProviderType.OPENAI, KEY, "m");
            for (String reply : new String[]{"```json\n{\"a\":1}\n```", "Sure! Here it is: {\"a\":1} Hope that helps.", "{\"a\":1}"}) {
                s.body = openAiReply(reply, "stop");
                assertEquals(1, adapter.generateJson(call, "SYS", "u").value().get("a").asInt());
            }
        }
    }

    @Test
    void aReplyCutOffByTheOutputLimitIsAFailureNotAPartialResult() throws Exception {
        try (FakeServer s = new FakeServer()) {
            AiCloudProperties p = props(s, ProviderType.OPENAI, ProviderType.ANTHROPIC, ProviderType.GEMINI);

            s.body = openAiReply("{\"a\":", "length");
            assertEquals(Kind.TRUNCATED, assertThrows(CloudProviderException.class, () -> openAi(p)
                    .generateJson(new ProviderCall(ProviderType.OPENAI, KEY, "m"), "S", "u")).getKind());

            s.body = "{\"content\":[{\"type\":\"text\",\"text\":\"{\\\"a\\\":\"}],\"stop_reason\":\"max_tokens\"}";
            assertEquals(Kind.TRUNCATED, assertThrows(CloudProviderException.class, () -> anthropic(p)
                    .generateJson(new ProviderCall(ProviderType.ANTHROPIC, KEY, "m"), "S", "u")).getKind());

            s.body = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{\\\"a\\\":\"}]},\"finishReason\":\"MAX_TOKENS\"}]}";
            assertEquals(Kind.TRUNCATED, assertThrows(CloudProviderException.class, () -> gemini(p)
                    .generateJson(new ProviderCall(ProviderType.GEMINI, KEY, "m"), "S", "u")).getKind());
        }
    }

    @Test
    void httpFailuresAreClassifiedSoTheChainAndTheUserKnowWhatIsWrong() throws Exception {
        int[] statuses = {401, 403, 402, 429, 404, 400, 500, 529};
        Kind[] expected = {Kind.AUTH, Kind.AUTH, Kind.RATE_LIMIT, Kind.RATE_LIMIT, Kind.MODEL_UNAVAILABLE,
                Kind.INVALID_REQUEST, Kind.PROVIDER_ERROR, Kind.PROVIDER_ERROR};
        try (FakeServer s = new FakeServer()) {
            AiCloudProperties p = props(s, ProviderType.OPENAI);
            OpenAiCompatibleAdapter adapter = openAi(p);
            for (int i = 0; i < statuses.length; i++) {
                s.status = statuses[i];
                s.body = "{\"error\":{\"message\":\"nope\"}}";
                CloudProviderException ex = assertThrows(CloudProviderException.class, () -> adapter
                        .chat(new ProviderCall(ProviderType.OPENAI, KEY, "m"), "S", history("user", "hi")));
                assertEquals(expected[i], ex.getKind());
                assertTrue(ex.getMessage().contains("HTTP " + statuses[i]));
            }
        }
    }

    @Test
    void errorMessagesNeverContainTheKeyEvenWhenTheProviderEchoesIt() throws Exception {
        try (FakeServer s = new FakeServer()) {
            AiCloudProperties p = props(s, ProviderType.OPENAI, ProviderType.ANTHROPIC, ProviderType.GEMINI);
            s.status = 401;
            s.body = "{\"error\":{\"message\":\"Incorrect API key provided: " + KEY
                    + " (also saw sk-another-secret-abcdef123456 and AIzaSyABCDEFGHIJKLMNOPQRSTUV). See docs.\"}}";

            List<CloudProviderException> errors = List.of(
                    assertThrows(CloudProviderException.class, () -> openAi(p).chat(
                            new ProviderCall(ProviderType.OPENAI, KEY, "m"), "S", history("user", "hi"))),
                    assertThrows(CloudProviderException.class, () -> anthropic(p).chat(
                            new ProviderCall(ProviderType.ANTHROPIC, KEY, "m"), "S", history("user", "hi"))),
                    assertThrows(CloudProviderException.class, () -> gemini(p).chat(
                            new ProviderCall(ProviderType.GEMINI, KEY, "m"), "S", history("user", "hi"))));
            for (CloudProviderException ex : errors) {
                assertFalse(ex.getMessage().contains(KEY));
                assertFalse(ex.getMessage().contains("another-secret"));
                assertFalse(ex.getMessage().contains("AIzaSyABCDEF"));
                assertTrue(ex.getMessage().contains("[redacted]"));
                assertTrue(ex.getMessage().contains("HTTP 401"));
            }
        }
    }

    @Test
    void aNonJsonBodyAndAnEmptyReplyAreBadResponses() throws Exception {
        try (FakeServer s = new FakeServer()) {
            AiCloudProperties p = props(s, ProviderType.OPENAI);
            OpenAiCompatibleAdapter adapter = openAi(p);
            ProviderCall call = new ProviderCall(ProviderType.OPENAI, KEY, "m");

            s.body = "<html>gateway error</html>";
            assertEquals(Kind.BAD_RESPONSE, assertThrows(CloudProviderException.class,
                    () -> adapter.chat(call, "S", history("user", "hi"))).getKind());

            s.body = openAiReply("", "stop");
            assertEquals(Kind.BAD_RESPONSE, assertThrows(CloudProviderException.class,
                    () -> adapter.chat(call, "S", history("user", "hi"))).getKind());
        }
    }

    @Test
    void anUnreachableServerIsReportedAsUnreachable() throws Exception {
        String deadUrl;
        try (FakeServer s = new FakeServer()) {
            deadUrl = s.baseUrl();
        }
        AiCloudProperties p = new AiCloudProperties();
        p.getEndpoints().put("openai", deadUrl);
        p.setTimeoutSeconds(5);
        assertEquals(Kind.UNREACHABLE, assertThrows(CloudProviderException.class, () -> openAi(p)
                .chat(new ProviderCall(ProviderType.OPENAI, KEY, "m"), "S", history("user", "hi"))).getKind());
    }

    @Test
    void aSlowServerTimesOutInsteadOfHangingTheCall() throws Exception {
        try (FakeServer s = new FakeServer()) {
            AiCloudProperties p = props(s, ProviderType.OPENAI);
            p.setTimeoutSeconds(1);
            s.delayMillis = 3000;
            assertEquals(Kind.TIMEOUT, assertThrows(CloudProviderException.class, () -> openAi(p)
                    .chat(new ProviderCall(ProviderType.OPENAI, KEY, "m"), "S", history("user", "hi"))).getKind());
        }
    }

    @Test
    void redirectsAreNeverFollowed() throws Exception {
        try (FakeServer s = new FakeServer()) {
            AiCloudProperties p = props(s, ProviderType.OPENAI);
            s.redirectTo = "/somewhere-else";
            CloudProviderException ex = assertThrows(CloudProviderException.class, () -> openAi(p)
                    .chat(new ProviderCall(ProviderType.OPENAI, KEY, "m"), "S", history("user", "hi")));
            assertTrue(ex.getMessage().contains("HTTP 302"));
            assertEquals(1, s.requests.size());
        }
    }

    // ------------------------------------------------------------------ Anthropic

    @Test
    void anthropicRequestShapeFollowsTheMessagesApi() throws Exception {
        try (FakeServer s = new FakeServer()) {
            s.body = ANTHROPIC_REPLY;
            AiCloudProperties p = props(s, ProviderType.ANTHROPIC);
            anthropic(p).chat(new ProviderCall(ProviderType.ANTHROPIC, KEY, "claude-test"), "SYS",
                    history("user", "a", "user", "b", "assistant", "c", "user", "d"));

            Captured c = s.last();
            assertEquals("/v1/messages", c.uri());
            assertEquals(KEY, c.headers().get("x-api-key"));
            assertEquals("2023-06-01", c.headers().get("anthropic-version"));
            assertNull(c.headers().get("authorization"));
            JsonNode body = mapper.readTree(c.body());
            assertEquals("claude-test", body.get("model").asText());
            assertEquals("SYS", body.get("system").asText());
            assertEquals(8192, body.get("max_tokens").asInt());
            assertEquals(3, body.get("messages").size());
            assertEquals("a\n\nb", body.get("messages").get(0).get("content").asText());
            assertEquals("user", body.get("messages").get(0).get("role").asText());
            assertEquals("assistant", body.get("messages").get(1).get("role").asText());
            assertEquals("user", body.get("messages").get(2).get("role").asText());
        }
    }

    @Test
    void anthropicConcatenatesTextBlocksAndMapsUsage() throws Exception {
        try (FakeServer s = new FakeServer()) {
            s.body = ANTHROPIC_REPLY;
            AiResult<String> r = anthropic(props(s, ProviderType.ANTHROPIC)).chat(
                    new ProviderCall(ProviderType.ANTHROPIC, KEY, "m"), "SYS", history("user", "hi"));
            assertEquals("hello", r.value());
            assertEquals(5L, r.usage().promptTokens());
            assertEquals(3L, r.usage().completionTokens());
        }
    }

    @Test
    void anthropicRefusesAConversationThatDoesNotStartWithTheUser() throws Exception {
        try (FakeServer s = new FakeServer()) {
            AiCloudProperties p = props(s, ProviderType.ANTHROPIC);
            assertEquals(Kind.INVALID_REQUEST, assertThrows(CloudProviderException.class, () -> anthropic(p).chat(
                    new ProviderCall(ProviderType.ANTHROPIC, KEY, "m"), "S", history("assistant", "x", "user", "y"))).getKind());
            assertEquals(0, s.requests.size());
        }
    }

    // ------------------------------------------------------------------ Gemini

    @Test
    void geminiRequestShapeAndTheKeyStaysOutOfTheUrl() throws Exception {
        try (FakeServer s = new FakeServer()) {
            s.body = GEMINI_REPLY;
            AiCloudProperties p = props(s, ProviderType.GEMINI);
            gemini(p).chat(new ProviderCall(ProviderType.GEMINI, KEY, "gemini-test"), "SYS",
                    history("user", "q", "assistant", "a", "user", "q2"));

            Captured c = s.last();
            assertEquals("/v1beta/models/gemini-test:generateContent", c.uri());
            assertEquals(KEY, c.headers().get("x-goog-api-key"));
            assertFalse(c.uri().contains("key="));
            assertFalse(c.uri().contains(KEY));
            JsonNode body = mapper.readTree(c.body());
            assertEquals("SYS", body.get("systemInstruction").get("parts").get(0).get("text").asText());
            assertEquals(3, body.get("contents").size());
            assertEquals("user", body.get("contents").get(0).get("role").asText());
            assertEquals("model", body.get("contents").get(1).get("role").asText());
            assertEquals("user", body.get("contents").get(2).get("role").asText());
            assertEquals(8192, body.get("generationConfig").get("maxOutputTokens").asInt());
            assertFalse(body.get("generationConfig").has("responseMimeType"));
        }
    }

    @Test
    void geminiJsonModeAsksForJsonAndCountsThinkingTokensAsOutput() throws Exception {
        try (FakeServer s = new FakeServer()) {
            s.body = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{\\\"a\\\":1}\"}]},\"finishReason\":\"STOP\"}],"
                    + "\"usageMetadata\":{\"promptTokenCount\":4,\"candidatesTokenCount\":2,\"thoughtsTokenCount\":10}}";
            AiResult<JsonNode> r = gemini(props(s, ProviderType.GEMINI)).generateJson(
                    new ProviderCall(ProviderType.GEMINI, KEY, "gemini-test"), "SYS", "u");

            assertEquals(1, r.value().get("a").asInt());
            assertEquals(4L, r.usage().promptTokens());
            assertEquals(12L, r.usage().completionTokens());
            JsonNode body = mapper.readTree(s.last().body());
            assertEquals("application/json", body.get("generationConfig").get("responseMimeType").asText());
        }
    }

    @Test
    void geminiBlockedPromptIsAFailureWithAReason() throws Exception {
        try (FakeServer s = new FakeServer()) {
            s.body = "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}";
            CloudProviderException ex = assertThrows(CloudProviderException.class, () -> gemini(props(s, ProviderType.GEMINI))
                    .chat(new ProviderCall(ProviderType.GEMINI, KEY, "m"), "S", history("user", "hi")));
            assertEquals(Kind.BAD_RESPONSE, ex.getKind());
            assertTrue(ex.getMessage().contains("blocked"));
        }
    }

    @Test
    void geminiRejectsModelIdsThatCouldEscapeTheUrlPath() throws Exception {
        try (FakeServer s = new FakeServer()) {
            AiCloudProperties p = props(s, ProviderType.GEMINI);
            for (String bad : new String[]{"a/b", "../x", "models/gemini:x", "a:b"}) {
                assertEquals(Kind.INVALID_REQUEST, assertThrows(CloudProviderException.class, () -> gemini(p)
                        .chat(new ProviderCall(ProviderType.GEMINI, KEY, bad), "S", history("user", "hi"))).getKind());
            }
            assertEquals(0, s.requests.size());
        }
    }

    // ------------------------------------------------------------------ shared pieces

    @Test
    void providerCallValidatesItsInputsAndMasksTheKeyWhenPrinted() {
        for (String badKey : new String[]{null, "short", "has space 12345", "line\nbreak12345", "x".repeat(600)}) {
            assertThrows(IllegalArgumentException.class, () -> new ProviderCall(ProviderType.OPENAI, badKey, "m"));
        }
        for (String badModel : new String[]{null, "", "a b", "x;y", "a?b", "a\\b"}) {
            assertThrows(IllegalArgumentException.class, () -> new ProviderCall(ProviderType.OPENAI, KEY, badModel));
        }
        ProviderCall call = new ProviderCall(ProviderType.OPENAI, KEY, "gpt-test");
        assertTrue(call.toString().contains("****"));
        assertFalse(call.toString().contains(KEY));
    }

    @Test
    void jsonSupportExtractsJsonFromRealisticModelOutput() {
        assertEquals(1, JsonSupport.parseModelJson(mapper, "{\"a\":1}").get("a").asInt());
        assertEquals(1, JsonSupport.parseModelJson(mapper, "```json\n{\"a\":1}\n```").get("a").asInt());
        assertEquals(1, JsonSupport.parseModelJson(mapper, "Sure! {\"a\":1} Done.").get("a").asInt());
        assertTrue(JsonSupport.parseModelJson(mapper, "[1,2]").isArray());
        for (String bad : new String[]{"no json here", "", "   ", null, "42"}) {
            assertEquals(Kind.BAD_RESPONSE, assertThrows(CloudProviderException.class,
                    () -> JsonSupport.parseModelJson(mapper, bad)).getKind());
        }
    }

    @Test
    void alternatingHistoryMergesNormalizesAndDropsBlanks() {
        List<Map<String, String>> merged = JsonSupport.alternatingHistory(
                history("user", "a", "user", "b", "assistant", "c", "system", "d", "user", "   ", "user", "f"), "assistant");
        assertEquals(3, merged.size());
        assertEquals("a\n\nb", merged.get(0).get("content"));
        assertEquals("assistant", merged.get(1).get("role"));
        assertEquals("d\n\nf", merged.get(2).get("content"));
        assertEquals("model", JsonSupport.alternatingHistory(history("assistant", "x"), "model").get(0).get("role"));
    }

    @Test
    void everyProviderTypeHasAnAdapterAndNoneServesEmbeddings() {
        AiCloudProperties p = new AiCloudProperties();
        CloudProviderFactory factory = new CloudProviderFactory(List.of(openAi(p), anthropic(p), gemini(p)));
        for (ProviderType type : ProviderType.values()) {
            AiProvider bound = factory.bind(type, KEY, "model-x");
            assertEquals(type.name().toLowerCase(), bound.getName());
            assertEquals(Set.of(AiCapability.CHAT, AiCapability.JSON_GENERATION), bound.getCapabilities());
            assertThrows(AiProvider.AiProviderException.class, () -> bound.embed("x"));
            assertFalse(bound.toString().contains(KEY));
        }
        assertThrows(IllegalStateException.class, () -> new CloudProviderFactory(List.of()).bind(ProviderType.OPENAI, KEY, "m"));
    }

    @Test
    void endpointsUseHttpsDefaultsUnlessAnOperatorOverridesThem() {
        AiCloudProperties p = new AiCloudProperties();
        ProviderEndpoints endpoints = new ProviderEndpoints(p);
        for (ProviderType type : ProviderType.values()) {
            assertTrue(endpoints.baseUrl(type).startsWith("https://"));
            assertFalse(endpoints.baseUrl(type).endsWith("/"));
        }
        p.getEndpoints().put("openai", " http://127.0.0.1:9/v1/ ");
        p.getEndpoints().put("groq", "   ");
        assertEquals("http://127.0.0.1:9/v1", endpoints.baseUrl(ProviderType.OPENAI));
        assertTrue(endpoints.baseUrl(ProviderType.GROQ).startsWith("https://"));
    }
}
