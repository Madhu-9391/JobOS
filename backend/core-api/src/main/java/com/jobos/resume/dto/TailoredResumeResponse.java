package com.jobos.resume.dto;

import java.util.List;
import java.util.UUID;

public record TailoredResumeResponse(
        UUID id,
        int version,
        UUID parentResumeId,
        int atsBefore,
        int atsAfter,
        List<String> addedKeywords,
        List<String> removedKeywords,
        String pdfDownloadUrl,   // null if PDF compilation failed/unavailable
        String docxDownloadUrl,  // null if DOCX conversion failed/unavailable
        String latexSource
) {
}
