package com.jobos.aiprovider.dto;

import jakarta.validation.constraints.Size;

/**
 * Every field is optional; null means "leave unchanged". apiKey replaces the stored key;
 * defaultModel set to an empty string clears the override.
 */
public record UpdateProviderRequest(
        @Size(min = 8, max = 512) String apiKey,
        @Size(max = 100) String defaultModel,
        Boolean enabled
) {
}
