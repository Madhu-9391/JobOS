package com.jobos.aiprovider.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.common.ai.AiResult;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One wire protocol. Stateless: the key and model arrive with each call, so a single instance
 * serves every user. Embeddings are intentionally absent - they are pinned to the local model.
 */
public interface CloudAiAdapter {

    Set<ProviderType> supportedTypes();

    AiResult<String> chat(ProviderCall call, String systemPrompt, List<Map<String, String>> conversationHistory);

    AiResult<JsonNode> generateJson(ProviderCall call, String systemPrompt, String userPrompt);
}
