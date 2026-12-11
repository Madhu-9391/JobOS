package com.jobos.common.ai;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The contract any AI provider must satisfy to be usable through AiHub. Methods return an
 * AiResult (value + reported token usage) that only AiHub unwraps; business services never
 * see providers or usage. A new provider implements this once - no service changes.
 */
public interface AiProvider {

    /** A short, stable, lowercase identifier - matched against routing config (e.g. "ollama"). */
    String getName();

    Set<AiCapability> getCapabilities();

    /** Plain-text multi-turn chat completion - conversational prose, not structured data. */
    AiResult<String> chat(String systemPrompt, List<Map<String, String>> conversationHistory);

    /** Forces the model to emit raw JSON only, parsed into a JsonNode. */
    AiResult<JsonNode> generateJson(String systemPrompt, String userPrompt);

    /** Returns a dense embedding vector for the given text. */
    AiResult<float[]> embed(String text);

    class AiProviderException extends RuntimeException {
        public AiProviderException(String message) {
            super(message);
        }

        public AiProviderException(String message, Throwable cause) {
            super(message, cause);
        }

        /**
         * True when the failure says the provider as a whole is unusable right now (bad key,
         * out of quota, unreachable) rather than one model. The hub then skips that provider's
         * remaining models instead of trying a lower tier that is certain to fail the same way.
         */
        public boolean isProviderWide() {
            return false;
        }
    }

    class AiProviderTimeoutException extends AiProviderException {
        public AiProviderTimeoutException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
