package com.jobos.aiprovider.dto;

import jakarta.validation.constraints.NotNull;

public record UpdateCloudSettingsRequest(@NotNull Boolean enabled) {
}
