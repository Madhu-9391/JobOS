package com.jobos.aiprovider.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.HashMap;
import java.util.Map;

/**
 * Operator-level settings for calling third-party providers (jobos.ai.cloud.*). Users never
 * supply URLs - they only supply keys - so the server can't be pointed at internal hosts.
 */
@Configuration
@ConfigurationProperties(prefix = "jobos.ai.cloud")
@Getter
@Setter
public class AiCloudProperties {

    /** Optional base-URL override per provider, keyed by lowercase type, e.g. to go through a proxy. */
    private Map<String, String> endpoints = new HashMap<>();

    /** Output cap sent to providers that require one. Too low truncates long JSON (e.g. a tailored resume). */
    private int maxOutputTokens = 8192;

    /** Per-request timeout. LLM calls are slow, so this is generous. */
    private int timeoutSeconds = 120;
}
