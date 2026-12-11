package com.jobos.careerintelligence.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CareerMemoryRequest(
        @NotBlank @Size(max = 120) String key,
        @NotBlank @Size(max = 40) String category,
        @NotBlank @Size(max = 4000) String content
) {}
