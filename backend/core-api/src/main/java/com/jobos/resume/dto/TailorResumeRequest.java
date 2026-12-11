package com.jobos.resume.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record TailorResumeRequest(
        @NotNull UUID jobId
) {
}
