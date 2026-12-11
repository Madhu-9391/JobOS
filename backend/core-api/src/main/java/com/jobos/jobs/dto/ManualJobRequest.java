package com.jobos.jobs.dto;

import jakarta.validation.constraints.NotBlank;
import org.hibernate.validator.constraints.URL;

public record ManualJobRequest(
        @NotBlank String title,
        @NotBlank String company,
        @NotBlank String description,
        @URL String applyUrl
) {
}
