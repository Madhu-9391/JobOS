package com.jobos.automationprefs.dto;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
public record AutomationPreferencesRequest(
        boolean autoDiscoverContacts,
        boolean autoSendReferrals,
        boolean autoSendFollowups,
        boolean autoSubmitApplications,
        String allowedAutoSubmitDomains,
        String companyDomainMappings,
        @Min(1) @Max(25) int maxAutoSubmissionsPerDay
) {}
