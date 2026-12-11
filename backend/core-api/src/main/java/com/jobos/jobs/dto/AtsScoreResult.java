package com.jobos.jobs.dto;

import java.util.List;

public record AtsScoreResult(
        int totalScore,
        int keywordScore,
        int semanticScore,
        int fitScore,
        double resumeMatchPct,
        List<String> matchedSkills,
        List<String> missingSkills,
        String priority, // GREEN / YELLOW / RED
        int contextualScore,
        String contextualRationale
) {
    public AtsScoreResult(int totalScore, int keywordScore, int semanticScore, int fitScore,
                          double resumeMatchPct, List<String> matchedSkills, List<String> missingSkills,
                          String priority) {
        this(totalScore, keywordScore, semanticScore, fitScore, resumeMatchPct, matchedSkills,
                missingSkills, priority, 0, "");
    }
}
