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
import java.util.regex.Pattern;

/**
 * Google Gemini via generateContent. The key goes in the x-goog-api-key header - Gemini would
 * also accept it as a ?key= query parameter, but URLs end up in logs and proxies, so that form
 * is never used. The model id is part of the URL path, so it is validated strictly.
 */
@Component
@RequiredArgsConstructor
public class GeminiAdapter implements CloudAiAdapter {

    private static final Pattern PATH_SAFE_MODEL = Pattern.compile("[A-Za-z0-9._-]{1,100}");

    private final CloudHttp http;
    private final ProviderEndpoints endpoints;
    private final AiCloudProperties properties;
    private final ObjectMapper mapper;

    @Override
    public Set<ProviderType> supportedTypes() {
        return EnumSet.of(ProviderType.GEMINI);
    }

    @Override
    public AiResult<String> chat(ProviderCall call, String systemPrompt, List<Map<String, String>> history) {
        List<Map<String, String>> contents = JsonSupport.alternatingHistory(history, "model");
        if (contents.isEmpty()) {
            throw new CloudProviderException(Kind.INVALID_REQUEST, "GEMINI: nothing to send");
        }
        JsonNode response = send(call, systemPrompt, contents, false);
        return new AiResult<>(text(response), usage(response));
    }

    @Override
    public AiResult<JsonNode> generateJson(ProviderCall call, String systemPrompt, String userPrompt) {
        JsonNode response = send(call, systemPrompt + JsonSupport.JSON_INSTRUCTION,
                List.of(Map.of("role", "user", "content", userPrompt)), true);
        if ("MAX_TOKENS".equals(response.path("candidates").path(0).path("finishReason").asText())) {
            throw new CloudProviderException(Kind.TRUNCATED, "GEMINI: reply hit the output limit before the JSON finished");
        }
        return new AiResult<>(JsonSupport.parseModelJson(mapper, text(response)), usage(response));
    }

    private JsonNode send(ProviderCall call, String systemPrompt, List<Map<String, String>> contents, boolean json) {
        if (!PATH_SAFE_MODEL.matcher(call.model()).matches()) {
            throw new CloudProviderException(Kind.INVALID_REQUEST, "GEMINI: model id contains characters that are not allowed");
        }
        ObjectNode body = mapper.createObjectNode();
        body.putObject("systemInstruction").putArray("parts").addObject().put("text", systemPrompt);
        ArrayNode array = body.putArray("contents");
        for (Map<String, String> m : contents) {
            ObjectNode content = array.addObject().put("role", m.get("role"));
            content.putArray("parts").addObject().put("text", m.get("content"));
        }
        ObjectNode config = body.putObject("generationConfig");
        config.put("maxOutputTokens", properties.getMaxOutputTokens());
        if (json) {
            config.put("responseMimeType", "application/json");
        }
        URI uri = URI.create(endpoints.baseUrl(ProviderType.GEMINI) + "/v1beta/models/" + call.model() + ":generateContent");
        return http.postJson(uri, Map.of("x-goog-api-key", call.apiKey()), body, call.apiKey(), "GEMINI");
    }

    private static String text(JsonNode response) {
        JsonNode candidate = response.path("candidates").path(0);
        StringBuilder out = new StringBuilder();
        for (JsonNode part : candidate.path("content").path("parts")) {
            out.append(part.path("text").asText(""));
        }
        if (out.toString().isBlank()) {
            String blocked = response.path("promptFeedback").path("blockReason").asText("");
            String finish = candidate.path("finishReason").asText("");
            String why = !blocked.isEmpty() ? "request blocked (" + blocked + ")"
                    : !finish.isEmpty() ? "no text returned (" + finish + ")" : "returned an empty reply";
            throw new CloudProviderException(Kind.BAD_RESPONSE, "GEMINI: " + why);
        }
        return out.toString();
    }

    private static AiUsage usage(JsonNode response) {
        JsonNode u = response.path("usageMetadata");
        // "Thinking" tokens are billed as output but reported separately.
        return new AiUsage(u.path("promptTokenCount").asLong(0),
                u.path("candidatesTokenCount").asLong(0) + u.path("thoughtsTokenCount").asLong(0));
    }
}
