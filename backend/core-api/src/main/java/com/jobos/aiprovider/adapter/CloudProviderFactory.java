package com.jobos.aiprovider.adapter;

import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.common.ai.AiProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/** Binds a user's key and a chosen model to the adapter that speaks that provider's protocol. */
@Component
@RequiredArgsConstructor
public class CloudProviderFactory {

    private final List<CloudAiAdapter> adapters;

    public AiProvider bind(ProviderType type, String apiKey, String model) {
        return bind(type, apiKey, model, failure -> {});
    }

    public AiProvider bind(ProviderType type, String apiKey, String model,
                           java.util.function.Consumer<CloudProviderException> onFailure) {
        CloudAiAdapter adapter = adapters.stream()
                .filter(a -> a.supportedTypes().contains(type))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No adapter is registered for " + type));
        return new BoundCloudProvider(adapter, new ProviderCall(type, apiKey, model), onFailure);
    }
}
