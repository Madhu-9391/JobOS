package com.jobos.discovery.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The user's OWN Apify API token. Never logged, never echoed back, stored encrypted for this user alone. */
public record ConnectApifyRequest(@NotBlank @Size(min = 8, max = 256) String token) {
}
