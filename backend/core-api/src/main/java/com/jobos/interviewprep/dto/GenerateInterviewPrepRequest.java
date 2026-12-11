package com.jobos.interviewprep.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record GenerateInterviewPrepRequest(
        @NotNull UUID jobId
) {
}
