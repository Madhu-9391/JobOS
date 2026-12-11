package com.jobos.aiprovider.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jobos.aiprovider.adapter.CloudProviderException.Kind;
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
 * The OpenAI chat-completions protocol, which OpenAI, Groq, DeepSeek, Together and OpenRouter
 * all speak - one adapter, five providers. Native JSON mode is requested only where it is known
 * to be supported; everywhere else (and as a backstop) the prompt asks for JSON and the reply
 * is parsed tolerantly.
 */
@Component
@RequiredArgsConstructor
public class OpenAiCompatibleAdapter implements CloudAiAdapter {

    private static final Set<ProviderType> TYPES = EnumSet.of(ProviderType.OPENAI, ProviderType.GROQ,
            ProviderType.DEEPSEEK, ProviderType.TOGETHER, ProviderType.OPENROUTER);
    private static final Set<ProviderType> NATIVE_JSON_MODE = EnumSet.of(ProviderType.OPENAI,
            ProviderType.GROQ, ProviderType.DEEPSEEK);

    private final CloudHttp http;
    private final ProviderEndpoints endpoints;
    private final ObjectMapper mapper;

    @Override
    public Set<ProviderType> supportedTypes() {
        return TYPES;
    }

    @Override
    public AiResult<String> chat(ProviderCall call, String systemPrompt, List<Map<String, String>> history) {
        ObjectNode body = baseBody(call, systemPrompt);
        ArrayNode messages = (ArrayNode) body.get("messages");
        for (Map<String, String> m : JsonSupport.alternatingHistory(history, "assistant")) {
            messages.addObject().put("role", m.get("role")).put("content", m.get("content"));
        }
        JsonNode response = send(call, body);
        return new AiResult<>(text(response, call), usage(response));
    }

    @Override
    public AiResult<JsonNode> generateJson(ProviderCall call, String systemPrompt, String userPrompt) {
        ObjectNode body = baseBody(call, systemPrompt + JsonSupport.JSON_INSTRUCTION);
        ((ArrayNode) body.get("messages")).addObject().put("role", "user").put("content", userPrompt);
        if (NATIVE_JSON_MODE.contains(call.type())) {
            body.putObject("response_format").put("type", "json_object");
        }
        JsonNode response = send(call, body);
        if ("length".equals(response.path("choices").path(0).path("finish_reason").asText())) {
            throw new CloudProviderException(Kind.TRUNCATED, call.type() + ": reply hit the output limit before the JSON finished");
        }
        return new AiResult<>(JsonSupport.parseModelJson(mapper, text(response, call)), usage(response));
    }

    private ObjectNode baseBody(ProviderCall call, String systemPrompt) {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", call.model());
        body.putArray("messages").addObject().put("role", "system").put("content", systemPrompt);
        return body;
    }

    private JsonNode send(ProviderCall call, ObjectNode body) {
        URI uri = URI.create(endpoints.baseUrl(call.type()) + "/chat/completions");
        return http.postJson(uri, Map.of("Authorization", "Bearer " + call.apiKey()), body,
                call.apiKey(), call.type().name());
    }

    private static String text(JsonNode response, ProviderCall call) {
        String content = response.path("choices").path(0).path("message").path("content").asText(null);
        if (content == null || content.isBlank()) {
            throw new CloudProviderException(Kind.BAD_RESPONSE, call.type() + ": returned an empty reply");
        }
        return content;
    }

    private static AiUsage usage(JsonNode response) {
        JsonNode u = response.path("usage");
        return new AiUsage(u.path("prompt_tokens").asLong(0), u.path("completion_tokens").asLong(0));
    }
}
