package com.jobos.aiprovider.adapter;

import com.jobos.aiprovider.config.AiCloudProperties;
import com.jobos.aiprovider.entity.ProviderType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Where each provider lives. These defaults are written from the providers' public API
 * documentation and have NOT been exercised against the live services from this build
 * environment - verify them (or override via jobos.ai.cloud.endpoints.<type>) before relying on them.
 */
@Component
@RequiredArgsConstructor
public class ProviderEndpoints {

    private static final Map<ProviderType, String> DEFAULTS = Map.of(
            ProviderType.OPENAI, "https://api.openai.com/v1",
            ProviderType.ANTHROPIC, "https://api.anthropic.com",
            ProviderType.GEMINI, "https://generativelanguage.googleapis.com",
            ProviderType.GROQ, "https://api.groq.com/openai/v1",
            ProviderType.DEEPSEEK, "https://api.deepseek.com",
            ProviderType.TOGETHER, "https://api.together.xyz/v1",
            ProviderType.OPENROUTER, "https://openrouter.ai/api/v1"
    );

    private final AiCloudProperties properties;

    /** Base URL without a trailing slash. */
    public String baseUrl(ProviderType type) {
        String override = properties.getEndpoints().get(type.name().toLowerCase());
        String url = (override == null || override.isBlank()) ? DEFAULTS.get(type) : override.trim();
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
