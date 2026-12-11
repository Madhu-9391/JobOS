package com.jobos.beastmode.dto;

/** Current persisted Beast Mode state returned to the control panel. */
public record BeastModeSettingsResponse(
        boolean enabled,
        int atsThreshold,
        int maxApplicationsPerDay
) {
}
