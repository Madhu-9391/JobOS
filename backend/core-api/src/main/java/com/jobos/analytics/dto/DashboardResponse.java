package com.jobos.analytics.dto;

import java.util.List;
import java.util.Map;

public record DashboardResponse(
        int totalApplications,
        Map<String, Long> applicationsByStage,
        double responseRatePct,       // % of applications that moved past APPLIED
        int offers,
        int resumeVersionsCreated,
        int emailsSent,               // follow-ups + referrals combined
        int referralsRequested,
        int referralsOpened,
        List<AtsTrendPoint> atsTrend,
        List<CompanyInsight> companyInsights,
        WeeklySummary lastSevenDays
) {
    public record AtsTrendPoint(String date, double avgAtsScore, int jobCount) {
    }

    public record CompanyInsight(String company, int applications, String latestStage) {
    }

    public record WeeklySummary(int applicationsSubmitted, int referralsRequested, int interviewsScheduled) {
    }
}
