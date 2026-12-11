package com.jobos.resume.dto;

import java.util.List;

public record ResumeDiffResponse(
        List<String> addedKeywords,
        List<String> removedKeywords,
        int atsBefore,
        int atsAfter,
        List<DiffLine> lines,
        List<String> matchedSkills,
        List<String> missingSkills
) {
    public record DiffLine(String type, String text) {
        // type: "EQUAL" | "INSERT" | "DELETE"
    }
}
