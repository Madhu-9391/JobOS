package com.jobos.automationprefs.dto;
import java.time.Instant;
public record AutomationPreferencesResponse(boolean autoDiscoverContacts, boolean autoSendReferrals, boolean autoSendFollowups,
        boolean autoSubmitApplications, String allowedAutoSubmitDomains, int maxAutoSubmissionsPerDay, String companyDomainMappings, Instant updatedAt) {}
