package com.jobos.aiprovider.adapter;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Helpers shared by the adapters: coping with models that wrap JSON, and with message-role rules. */
final class JsonSupport {

    /** Appended to the system prompt for JSON requests: not every provider has a native JSON mode. */
    static final String JSON_INSTRUCTION =
            "\n\nRespond with one valid JSON object only - no prose and no markdown code fences.";

    private JsonSupport() {
    }

    /** Parses model output as JSON, tolerating a markdown fence or prose around the object. */
    static JsonNode parseModelJson(ObjectMapper mapper, String text) {
        String s = text == null ? "" : text.trim();
        if (s.startsWith("```")) {
            int firstLineEnd = s.indexOf('\n');
            int closingFence = s.lastIndexOf("```");
            if (firstLineEnd > 0 && closingFence > firstLineEnd) {
                s = s.substring(firstLineEnd + 1, closingFence).trim();
            }
        }
        JsonNode node = tryParse(mapper, s);
        if (node == null) {
            int start = s.indexOf('{');
            int end = s.lastIndexOf('}');
            if (start >= 0 && end > start) {
                node = tryParse(mapper, s.substring(start, end + 1));
            }
        }
        if (node == null || !node.isContainerNode()) {
            throw new CloudProviderException(CloudProviderException.Kind.BAD_RESPONSE,
                    "Model did not return valid JSON");
        }
        return node;
    }

    private static JsonNode tryParse(ObjectMapper mapper, String s) {
        try {
            return mapper.readTree(s);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    /**
     * Normalizes chat history for providers that demand strictly alternating roles: anything
     * that is not "assistant" becomes "user", blanks are dropped, and consecutive same-role
     * messages are merged (e.g. two user messages left behind by a failed reply).
     */
    static List<Map<String, String>> alternatingHistory(List<Map<String, String>> history, String assistantRole) {
        List<Map<String, String>> merged = new ArrayList<>();
        for (Map<String, String> message : history) {
            String content = message.get("content");
            if (content == null || content.isBlank()) {
                continue;
            }
            String role = "assistant".equals(message.get("role")) ? assistantRole : "user";
            if (!merged.isEmpty() && merged.get(merged.size() - 1).get("role").equals(role)) {
                Map<String, String> last = merged.remove(merged.size() - 1);
                merged.add(Map.of("role", role, "content", last.get("content") + "\n\n" + content));
            } else {
                merged.add(Map.of("role", role, "content", content));
            }
        }
        return merged;
    }
}
