package com.jobos.discovery.properties;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Operator-level settings for talking to Apify. There is deliberately NO token or key property: the
 * platform has no Apify account of its own. Each user connects their own key, which is stored encrypted
 * for them alone and is only ever used for their own sources.
 */
@Configuration
@ConfigurationProperties(prefix = "jobos.discovery.apify")
@Getter
@Setter
public class ApifyProperties {

    /** Where Apify's API lives. Operator-only: users supply a token and an actor id, never a URL. */
    private String baseUrl = "https://api.apify.com";

    /** Per API call. */
    private int timeoutSeconds = 60;

    /** How long Apify may let one actor run before stopping it. */
    private int runTimeoutSeconds = 900;

    /** Dataset items fetched per call. */
    private int pageSize = 100;
}
