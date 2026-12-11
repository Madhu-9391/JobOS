package com.jobos.coverletter.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record GenerateCoverLetterRequest(
        @NotNull UUID jobId,
        UUID applicationId // optional - links it to a tracked application if one exists
) {
}
