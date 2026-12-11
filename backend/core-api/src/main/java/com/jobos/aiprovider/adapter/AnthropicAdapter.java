package com.jobos.aiprovider.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jobos.aiprovider.adapter.CloudProviderException.Kind;
import com.jobos.aiprovider.config.AiCloudProperties;
import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.common.ai.AiResult;
import com.jobos.common.ai.AiUsage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Claude via the Messages API. It has no native JSON mode, so JSON is requested in the prompt
 * and parsed tolerantly (no assistant "prefill", which newer models reject). Its rules differ
 * from OpenAI's: the system prompt is a separate field, max_tokens is mandatory, and roles
 * must strictly alternate starting with the user.
 */
@Component
@RequiredArgsConstructor
public class AnthropicAdapter implements CloudAiAdapter {

    private static final String API_VERSION = "2023-06-01";

    private final CloudHttp http;
    private final ProviderEndpoints endpoints;
    private final AiCloudProperties properties;
    private final ObjectMapper mapper;

    @Override
    public Set<ProviderType> supportedTypes() {
        return EnumSet.of(ProviderType.ANTHROPIC);
    }

    @Override
    public AiResult<String> chat(ProviderCall call, String systemPrompt, List<Map<String, String>> history) {
        List<Map<String, String>> messages = JsonSupport.alternatingHistory(history, "assistant");
        if (messages.isEmpty() || !"user".equals(messages.get(0).get("role"))) {
            throw new CloudProviderException(Kind.INVALID_REQUEST, "ANTHROPIC: a conversation must start with a user message");
        }
        JsonNode response = send(call, systemPrompt, messages);
        return new AiResult<>(text(response), usage(response));
    }

    @Override
    public AiResult<JsonNode> generateJson(ProviderCall call, String systemPrompt, String userPrompt) {
        JsonNode response = send(call, systemPrompt + JsonSupport.JSON_INSTRUCTION,
                List.of(Map.of("role", "user", "content", userPrompt)));
        if ("max_tokens".equals(response.path("stop_reason").asText())) {
            throw new CloudProviderException(Kind.TRUNCATED, "ANTHROPIC: reply hit the output limit before the JSON finished");
        }
        return new AiResult<>(JsonSupport.parseModelJson(mapper, text(response)), usage(response));
    }

    private JsonNode send(ProviderCall call, String systemPrompt, List<Map<String, String>> messages) {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", call.model());
        body.put("max_tokens", properties.getMaxOutputTokens());
        body.put("system", systemPrompt);
        ArrayNode array = body.putArray("messages");
        for (Map<String, String> m : messages) {
            array.addObject().put("role", m.get("role")).put("content", m.get("content"));
        }
        URI uri = URI.create(endpoints.baseUrl(ProviderType.ANTHROPIC) + "/v1/messages");
        return http.postJson(uri, Map.of("x-api-key", call.apiKey(), "anthropic-version", API_VERSION),
                body, call.apiKey(), "ANTHROPIC");
    }

    private static String text(JsonNode response) {
        StringBuilder out = new StringBuilder();
        for (JsonNode block : response.path("content")) {
            if ("text".equals(block.path("type").asText())) {
                out.append(block.path("text").asText(""));
            }
        }
        if (out.toString().isBlank()) {
            throw new CloudProviderException(Kind.BAD_RESPONSE, "ANTHROPIC: returned an empty reply");
        }
        return out.toString();
    }

    private static AiUsage usage(JsonNode response) {
        JsonNode u = response.path("usage");
        return new AiUsage(u.path("input_tokens").asLong(0), u.path("output_tokens").asLong(0));
    }
}
