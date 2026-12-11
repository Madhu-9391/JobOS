package com.jobos.common.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The first (and, until a second provider is added, only) real AiProvider implementation.
 * This is the former OllamaClient's exact logic, unchanged in behavior - folded directly into the
 * new interface rather than kept as a parallel class, since maintaining both would be the
 * duplicate-logic problem the abstraction exists to avoid.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OllamaProvider implements AiProvider {

    private static final Set<AiCapability> CAPABILITIES =
            Set.of(AiCapability.CHAT, AiCapability.JSON_GENERATION, AiCapability.EMBEDDING);

    private final RestClient ollamaRestClient;
    private final ObjectMapper objectMapper;

    @Value("${jobos.ai.ollama.chat-model}")
    private String chatModel;

    @Value("${jobos.ai.ollama.embed-model}")
    private String embedModel;

    public String modelFor(AiCapability capability) { return capability==AiCapability.EMBEDDING ? embedModel : chatModel; }

    public OllamaProvider forChatModel(String model) {
        if(model==null||model.isBlank())return this;
        if(!model.matches("[A-Za-z0-9._:/-]{1,100}")||model.toLowerCase(java.util.Locale.ROOT).contains("embed"))
            throw new AiProviderException("Choose an installed local chat model.");
        var bound=new OllamaProvider(ollamaRestClient,objectMapper);
        bound.chatModel=model;bound.embedModel=embedModel;
        return bound;
    }

    public java.util.List<String> installedChatModels() {
        try{
            JsonNode root=ollamaRestClient.get().uri("/api/tags").retrieve().body(JsonNode.class);
            if(root==null)return java.util.List.of();
            var models=new java.util.ArrayList<String>();
            root.path("models").forEach(node->{String id=node.path("name").asText("");if(id.matches("[A-Za-z0-9._:/-]{1,100}")&&!id.toLowerCase(java.util.Locale.ROOT).contains("embed"))models.add(id);});
            return java.util.List.copyOf(models);
        }catch(RuntimeException failure){return java.util.List.of();}
    }

    /** Ollama reports token counts on chat responses (absent on embeddings). */
    private static AiUsage usageOf(Map<?, ?> response) {
        return new AiUsage(asLong(response.get("prompt_eval_count")), asLong(response.get("eval_count")));
    }

    private static long asLong(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    @Override
    public String getName() {
        return "ollama";
    }

    @Override
    public Set<AiCapability> getCapabilities() {
        return CAPABILITIES;
    }

    @Override
    public AiResult<String> chat(String systemPrompt, List<Map<String, String>> conversationHistory) {
        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", systemPrompt));
        messages.addAll(conversationHistory);

        Map<String, Object> requestBody = Map.of(
                "model", chatModel,
                "stream", false,
                "messages", messages
        );

        Map<?, ?> response = postJson("/api/chat", requestBody);

        if (response == null) {
            throw new AiProviderException("Ollama returned an empty response");
        }

        Object messageValue = response.get("message");
        if (!(messageValue instanceof Map<?, ?> message) || !(message.get("content") instanceof String content)) {
            throw new AiProviderException("Ollama response did not contain chat content");
        }
        return new AiResult<>(content, usageOf(response));
    }

    @Override
    public AiResult<JsonNode> generateJson(String systemPrompt, String userPrompt) {
        Map<String, Object> requestBody = Map.of(
                "model", chatModel,
                "stream", false,
                "format", "json",
                "messages", List.of(
                        Map.of("role", "system", "content", systemPrompt),
                        Map.of("role", "user", "content", userPrompt)
                )
        );

        Map<?, ?> response = postJson("/api/chat", requestBody);

        if (response == null) {
            throw new AiProviderException("Ollama returned an empty response");
        }

        Object messageValue = response.get("message");
        if (!(messageValue instanceof Map<?, ?> message) || !(message.get("content") instanceof String content)) {
            throw new AiProviderException("Ollama response did not contain JSON chat content");
        }

        try {
            return new AiResult<>(objectMapper.readTree(content), usageOf(response));
        } catch (Exception e) {
            log.warn("Failed to parse Ollama JSON output ({})", e.getClass().getSimpleName());
            throw new AiProviderException("Model did not return valid JSON");
        }
    }

    @Override
    public AiResult<float[]> embed(String text) {
        Map<String, Object> requestBody = Map.of(
                "model", embedModel,
                "prompt", text
        );

        Map<?, ?> response = postJson("/api/embeddings", requestBody);

        if (response == null || !response.containsKey("embedding")) {
            throw new AiProviderException("Ollama returned no embedding");
        }

        @SuppressWarnings("unchecked")
        List<Double> embeddingList = (List<Double>) response.get("embedding");
        float[] result = new float[embeddingList.size()];
        for (int i = 0; i < embeddingList.size(); i++) {
            result[i] = embeddingList.get(i).floatValue();
        }
        return AiResult.of(result);
    }

    private Map<?, ?> postJson(String uri, Map<String, Object> requestBody) {
        try {
            String body = ollamaRestClient.post()
                    .uri(uri)
                    .body(requestBody)
                    .retrieve()
                    .body(String.class);
            if (body == null || body.isBlank()) {
                throw new AiProviderException("Ollama returned an empty response");
            }
            return objectMapper.readValue(body, Map.class);
        } catch (ResourceAccessException e) {
            if (hasCause(e, SocketTimeoutException.class)) {
                throw new AiProviderTimeoutException("Ollama request timed out for " + uri, e);
            }
            throw new AiProviderException("Ollama request failed for " + uri, e);
        } catch (RestClientResponseException e) {
            throw new AiProviderException("Ollama returned HTTP " + e.getStatusCode().value()
                    + " for " + uri, e);
        } catch (RestClientException e) {
            throw new AiProviderException("Could not read Ollama response for " + uri, e);
        } catch (JsonProcessingException e) {
            throw new AiProviderException("Ollama returned an invalid response for " + uri, e);
        }
    }

    private boolean hasCause(Throwable error, Class<? extends Throwable> type) {
        Throwable current = error;
        int depth = 0;
        while (current != null && depth++ < 12) {
            if (type.isInstance(current)) {
                return true;
            }
            if (current.getCause() == current) {
                break;
            }
            current = current.getCause();
        }
        return false;
    }
}
