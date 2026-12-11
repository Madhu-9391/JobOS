package com.jobos.coach.dto;

import java.util.List;

public record SkillGapResponse(
        List<SkillGapEntry> topMissingSkills,
        int jobsAnalyzed
) {
    public record SkillGapEntry(String skill, int missingFromCount, double missingFromPct) {
    }
}
