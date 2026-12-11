package com.jobos.copilot.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;

public record StartProfileResumeSyncRequest(
        @NotNull UUID resumeId,
        @NotBlank @Pattern(regexp = "(?i)NAUKRI|WELLFOUND") String platform,
        @NotBlank String profileUrl
) { }
