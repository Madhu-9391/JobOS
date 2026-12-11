package com.jobos.jobs.dto;

import java.util.List;

public record JdKeywords(
        List<String> requiredSkills,
        List<String> preferredSkills,
        Integer yearsExperience,
        String educationLevel,
        List<String> tools
) {
    public JdKeywords {
        requiredSkills = requiredSkills != null ? requiredSkills : List.of();
        preferredSkills = preferredSkills != null ? preferredSkills : List.of();
        tools = tools != null ? tools : List.of();
    }
}
