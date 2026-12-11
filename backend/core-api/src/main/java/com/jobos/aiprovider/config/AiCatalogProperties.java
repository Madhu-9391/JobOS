package com.jobos.aiprovider.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Operator overrides for the model catalog (jobos.ai.catalog.*). Everything defaults to what is
 * baked into ModelCatalog, so this is empty unless someone disagrees with the built-in choices.
 */
@Configuration
@ConfigurationProperties(prefix = "jobos.ai.catalog")
@Getter
@Setter
public class AiCatalogProperties {

    /** provider -> tier -> model id, merged over the defaults, e.g. models.openai.flagship=gpt-5 */
    private Map<String, Map<String, String>> models = new HashMap<>();

    /** task (lowercase name) -> rule, replacing that task's defaults, e.g. tasks.resume_tailoring.tier=balanced */
    private Map<String, TaskRule> tasks = new HashMap<>();

    /** How many cloud models are tried per call before the local model. */
    private int maxCloudAttempts = 4;

    @Getter
    @Setter
    public static class TaskRule {
        /** flagship | balanced | fast - the best tier this task should start at; blank keeps the default */
        private String tier;
        /** provider preference order for this task; empty keeps the default */
        private List<String> providers = new ArrayList<>();
    }
}
