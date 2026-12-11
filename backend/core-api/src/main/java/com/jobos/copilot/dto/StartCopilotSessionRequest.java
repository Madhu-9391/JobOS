package com.jobos.copilot.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record StartCopilotSessionRequest(
        @NotNull UUID jobId,
        UUID resumeId
) {
}
