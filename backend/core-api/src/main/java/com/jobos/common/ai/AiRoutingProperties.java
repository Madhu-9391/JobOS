package com.jobos.common.ai;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.HashMap;
import java.util.Map;

/**
 * Binds jobos.ai.routing.* - which provider handles each task, and (optionally) which provider
 * to retry with if the primary fails at runtime. Both maps are empty by default: every task
 * resolves to jobos.ai.default-provider and no fallback is attempted, so this ships with zero
 * required config changes - the whole point of Phase 1 being additive rather than breaking.
 *
 * Keys are the lowercase AiTaskType name, e.g. "resume_tailoring".
 */
@Configuration
@ConfigurationProperties(prefix = "jobos.ai.routing")
@Getter
@Setter
public class AiRoutingProperties {

    /** task -> primary provider name (jobos.ai.routing.tasks.<task>) */
    private Map<String, String> tasks = new HashMap<>();

    /** task -> provider to retry with if the primary throws (jobos.ai.routing.fallbacks.<task>) */
    private Map<String, String> fallbacks = new HashMap<>();

    public String resolveProviderName(AiTaskType taskType, String defaultProviderName) {
        return tasks.getOrDefault(key(taskType), defaultProviderName);
    }

    /** @return the configured fallback provider name for this task, or null if none is configured */
    public String resolveFallbackProviderName(AiTaskType taskType) {
        return fallbacks.get(key(taskType));
    }

    private static String key(AiTaskType taskType) {
        return taskType.name().toLowerCase();
    }
}
