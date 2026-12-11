package com.jobos.application.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record CreateApplicationRequest(
        @NotNull UUID jobId,
        UUID resumeId // optional - the tailored resume version used, if any
) {
}
