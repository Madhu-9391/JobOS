package com.jobos.aiprovider.dto;

import com.jobos.aiprovider.entity.ProviderType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * cloudConsent must be true: adding a provider means resumes and job descriptions will be sent
 * to that third party, so the user has to say so explicitly. defaultModel is optional - when
 * set it overrides the model the hub would otherwise choose for every task on this provider.
 */
public record CreateProviderRequest(
        @NotNull ProviderType providerType,
        @NotBlank @Size(min = 8, max = 512) String apiKey,
        @Size(max = 100) String defaultModel,
        boolean cloudConsent
) {
}
