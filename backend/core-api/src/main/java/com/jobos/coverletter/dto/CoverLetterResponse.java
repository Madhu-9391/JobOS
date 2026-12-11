package com.jobos.coverletter.dto;

import java.time.Instant;
import java.util.UUID;

public record CoverLetterResponse(
        UUID id,
        String status,
        String content,
        String pdfDownloadUrl,
        String error,
        Instant createdAt,
        Instant completedAt
) {
}
