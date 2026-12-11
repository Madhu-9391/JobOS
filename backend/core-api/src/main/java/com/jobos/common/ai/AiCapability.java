package com.jobos.common.ai;

/**
 * What a given AiProvider can actually do. Ollama supports all three today; a future cloud
 * provider might support CHAT + JSON_GENERATION but not EMBEDDING (or vice versa), and
 * AiHub's routing should be able to account for that once more than one provider exists.
 */
public enum AiCapability {
    CHAT,
    JSON_GENERATION,
    EMBEDDING
}
