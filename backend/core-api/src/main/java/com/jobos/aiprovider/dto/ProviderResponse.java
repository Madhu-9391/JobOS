package com.jobos.aiprovider.dto;

import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.aiprovider.entity.UserAiProvider;

import java.time.Instant;
import java.util.UUID;

/** Deliberately has no field for the key - not even encrypted. keyLast4 is all that is ever shown. */
public record ProviderResponse(
        UUID id,
        ProviderType providerType,
        String keyLast4,
        String defaultModel,
        boolean enabled,
        Instant cloudConsentAt,
        UserAiProvider.TestStatus lastTestStatus,
        Instant lastTestedAt,
        Instant createdAt
) {
}
