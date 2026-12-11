package com.jobos.beastmode.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * User-configurable Beast Mode pipeline limits. External side effects (application submission,
 * referral email and follow-up email) are separately controlled by AutomationPreferences and
 * are executed only when their respective user permissions and policy checks pass.
 */
public record BeastModeConfig(
        @Min(50) @Max(100) int atsThreshold,          // 50-100
        @Min(1) @Max(100) int maxApplicationsPerDay  // hard per-day queue cap
) {
    public static BeastModeConfig fromStored(com.fasterxml.jackson.databind.JsonNode stored) {
        var defaults = defaults();
        if (stored == null || !stored.isObject()) return defaults;
        int threshold = stored.path("atsThreshold").asInt(defaults.atsThreshold());
        int limit = stored.path("maxApplicationsPerDay").asInt(defaults.maxApplicationsPerDay());
        return new BeastModeConfig(Math.max(50, Math.min(100, threshold)), Math.max(1, Math.min(100, limit)));
    }

    public static BeastModeConfig defaults() {
        return new BeastModeConfig(75, 5);
    }
}
