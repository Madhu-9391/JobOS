package com.jobos.discovery.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.discovery.entity.DiscoverySource;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * acknowledged must be true for portals whose terms prohibit automated collection (LinkedIn, Naukri, Wellfound,
 * Instahyre): it records that the user chose to use their own Apify account to collect from them.
 */
public record CreateSourceRequest(
        @NotBlank @Size(max = 100) String label,
        @NotNull DiscoverySource.Portal portal,
        @NotBlank @Size(max = 200) String actorId,
        JsonNode input,
        JsonNode fieldMapping,
        Integer maxItems,
        Integer intervalMinutes,
        boolean acknowledged
) {
}
