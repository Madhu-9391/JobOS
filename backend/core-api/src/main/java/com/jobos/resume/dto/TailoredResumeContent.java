package com.jobos.resume.dto;

import java.util.List;

public record TailoredResumeContent(
        String fullName,
        String contactLine,          // e.g. "email@example.com | (555) 555-5555 | linkedin.com/in/x"
        String summary,
        List<String> skills,
        List<ExperienceEntry> experience,
        List<String> educationLines,
        List<String> addedKeywords,
        List<String> removedKeywords
) {
    public record ExperienceEntry(
            String company,
            String title,
            String dates,
            List<String> bullets
    ) {
    }
}
