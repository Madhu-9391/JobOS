package com.jobos.copilot.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class AutomationClientConfig {

    @Bean
    public RestClient automationRestClient(
            @Value("${jobos.automation.base-url}") String baseUrl,
            @Value("${AUTOMATION_API_TOKEN}") String serviceToken) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(10_000);
        // Opening a real browser + navigating + filling a form can take 15-30s.
        requestFactory.setReadTimeout(60_000);

        if (serviceToken == null || serviceToken.length() < 32) {
            throw new IllegalStateException("AUTOMATION_API_TOKEN must contain at least 32 characters");
        }

        return RestClient.builder()
                .baseUrl(baseUrl)
                .defaultHeader("Authorization", "Bearer " + serviceToken)
                .requestFactory(requestFactory)
                .build();
    }
}
