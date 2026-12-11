package com.jobos.copilot.dto;

import java.util.List;

public record AutomationSessionResponse(
        String id,
        String platform,
        String applicationUrl,
        String status,
        List<DetectedFieldDto> detectedFields,
        String screenshotBase64,
        String message,
        long createdAt,
        Integer pagesVisited,
        List<String> unresolvedRequiredFields,
        Boolean autoSubmitAttempted
) {
    public record DetectedFieldDto(
            String selector,
            String label,
            String fieldType,
            String filledValue,
            boolean required,
            Boolean needsHuman,
            String reason
    ) {
    }
}
