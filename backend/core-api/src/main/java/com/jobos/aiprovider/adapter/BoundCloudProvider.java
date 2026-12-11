package com.jobos.aiprovider.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.common.ai.AiCapability;
import com.jobos.common.ai.AiProvider;
import com.jobos.common.ai.AiResult;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A cloud adapter bound to one user's key and one model - an ordinary AiProvider, so the hub's
 * metering and fallback machinery treats it like any other. Short-lived: created for a call
 * chain, never cached, because it holds a plaintext key.
 */
public final class BoundCloudProvider implements AiProvider {

    private static final Set<AiCapability> CAPABILITIES = EnumSet.of(AiCapability.CHAT, AiCapability.JSON_GENERATION);

    private final CloudAiAdapter adapter;
    private final ProviderCall call;
    private final java.util.function.Consumer<CloudProviderException> onFailure;

    public BoundCloudProvider(CloudAiAdapter adapter, ProviderCall call) {
        this(adapter, call, failure -> {});
    }

    public BoundCloudProvider(CloudAiAdapter adapter, ProviderCall call,
                              java.util.function.Consumer<CloudProviderException> onFailure) {
        this.adapter = adapter;
        this.call = call;
        this.onFailure = onFailure;
    }

    @Override
    public String getName() {
        return call.type().name().toLowerCase();
    }

    public String getModel() {
        return call.model();
    }

    @Override
    public Set<AiCapability> getCapabilities() {
        return CAPABILITIES;
    }

    @Override
    public AiResult<String> chat(String systemPrompt, List<Map<String, String>> conversationHistory) {
        try { return adapter.chat(call, systemPrompt, conversationHistory); }
        catch (CloudProviderException failure) { onFailure.accept(failure); throw failure; }
    }

    @Override
    public AiResult<JsonNode> generateJson(String systemPrompt, String userPrompt) {
        try { return adapter.generateJson(call, systemPrompt, userPrompt); }
        catch (CloudProviderException failure) { onFailure.accept(failure); throw failure; }
    }

    @Override
    public AiResult<float[]> embed(String text) {
        throw new AiProviderException("Cloud providers do not serve embeddings - they are pinned to the local model");
    }

    @Override
    public String toString() {
        return "BoundCloudProvider[" + call + "]";
    }
}
