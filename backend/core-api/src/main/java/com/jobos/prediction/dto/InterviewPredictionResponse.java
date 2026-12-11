package com.jobos.prediction.dto;

import java.util.List;

public record InterviewPredictionResponse(
        int interviewProbabilityPct,
        int responseProbabilityPct,
        Integer expectedResponseDays,   // null if not enough history to estimate
        int difficultyScore,            // 0-100, higher = bigger stretch from your current skill match
        int confidencePct,              // how much this user's own history backs these numbers
        String confidenceNote,
        List<String> recommendations
) {
}
