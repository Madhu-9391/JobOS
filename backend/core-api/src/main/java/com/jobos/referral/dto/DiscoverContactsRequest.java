package com.jobos.referral.dto;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
public record DiscoverContactsRequest(@NotBlank String company,
        @NotBlank @Pattern(regexp = "(?i)([a-z0-9-]+\\.)+[a-z]{2,}") String domain) {}
