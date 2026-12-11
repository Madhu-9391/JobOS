package com.jobos.resume.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UploadMasterResumeRequest(
        @NotBlank
        @Size(min = 50, max = 50_000, message = "Resume text should be between 50 and 50,000 characters")
        String rawText
) {
}
