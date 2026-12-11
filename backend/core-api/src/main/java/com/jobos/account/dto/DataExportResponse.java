package com.jobos.account.dto;

import java.time.Instant;
import java.util.List;

public record DataExportResponse(
        ProfileExport profile,
        ResumeExport masterResume,
        List<ApplicationExport> applications,
        List<ContactExport> contacts,
        Instant exportedAt
) {
    public record ProfileExport(String email, String fullName, Instant createdAt) {
    }

    public record ResumeExport(String rawText, Object extractedJson) {
    }

    public record ApplicationExport(String jobTitle, String company, String stage,
                                     Instant appliedAt, String notes) {
    }

    public record ContactExport(String company, String name, String role, String email) {
    }
}
