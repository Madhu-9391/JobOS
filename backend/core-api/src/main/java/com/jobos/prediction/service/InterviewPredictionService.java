package com.jobos.prediction.service;

import com.jobos.application.entity.Application;
import com.jobos.application.entity.ApplicationEvent;
import com.jobos.application.repository.ApplicationEventRepository;
import com.jobos.application.repository.ApplicationRepository;
import com.jobos.common.exception.AuthException;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.entity.JobMatch;
import com.jobos.jobs.repository.JobMatchRepository;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.prediction.dto.InterviewPredictionResponse;
import com.jobos.referral.repository.ContactRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Every number here traces back to either (a) this specific job's own ATS sub-scores, or
 * (b) the user's own historical application outcomes. There is deliberately no "company
 * hiring trends," "competition level," or "recruiter activity" factor from the original
 * Module 11 spec — those would require scraping/buying real labor-market data we don't have
 * a free, honest source for, and a fabricated number dressed up as a prediction is worse than
 * not having that number at all. What's here is real and reproducible; the confidence score
 * exists specifically to communicate how much of a guess the rest still is with a thin
 * application history.
 */
@Service
@RequiredArgsConstructor
public class InterviewPredictionService {

    private static final List<Application.Stage> INTERVIEW_STAGES = List.of(
            Application.Stage.HR_ROUND, Application.Stage.TECHNICAL,
            Application.Stage.MANAGER_ROUND, Application.Stage.OFFER
    );
    private static final List<Application.Stage> RESPONDED_STAGES = List.of(
            Application.Stage.OA, Application.Stage.ASSIGNMENT, Application.Stage.HR_ROUND,
            Application.Stage.TECHNICAL, Application.Stage.MANAGER_ROUND, Application.Stage.OFFER
    );
    private static final double NEUTRAL_RATE_WHEN_NO_HISTORY = 50.0;
    private static final int CONFIDENCE_PER_APPLICATION = 10; // 10 tracked applications = 100% confidence

    private final JobMatchRepository jobMatchRepository;
    private final JobRepository jobRepository;
    private final ApplicationRepository applicationRepository;
    private final ApplicationEventRepository applicationEventRepository;
    private final ContactRepository contactRepository;

    @Transactional(readOnly = true)
    public InterviewPredictionResponse predict(UUID userId, UUID jobId) {
        JobMatch match = jobMatchRepository.findByUserIdAndJobId(userId, jobId)
                .orElseThrow(() -> new AuthException("JOB_NOT_FOUND", "This job hasn't been scored for you yet"));
        Job job = jobRepository.findVisibleById(jobId, userId)
                .orElseThrow(() -> new AuthException("JOB_NOT_FOUND", "Job not found"));

        List<Application> pastApplications = applicationRepository.findByUserIdOrderByLastActivityAtDesc(userId);
        int totalApps = pastApplications.size();

        double historicalInterviewRate = totalApps == 0 ? NEUTRAL_RATE_WHEN_NO_HISTORY
                : (countInStages(pastApplications, INTERVIEW_STAGES) * 100.0) / totalApps;
        double historicalResponseRate = totalApps == 0 ? NEUTRAL_RATE_WHEN_NO_HISTORY
                : (countInStages(pastApplications, RESPONDED_STAGES) * 100.0) / totalApps;

        boolean hasReferralContact = !contactRepository
                .findByUserIdAndCompanyFuzzy(userId, job.getCompany()).isEmpty();
        int referralBonus = hasReferralContact ? 10 : 0;

        double resumeMatchPct = match.getResumeMatchPct().doubleValue();

        int interviewProbability = clamp(
                (int) Math.round(0.45 * match.getAtsScore() + 0.35 * historicalInterviewRate + 0.20 * resumeMatchPct)
                        + referralBonus
        );
        int responseProbability = clamp(
                (int) Math.round(0.5 * match.getAtsScore() + 0.5 * historicalResponseRate) + (referralBonus / 2)
        );
        int difficultyScore = clamp((int) Math.round(100 - resumeMatchPct));

        int confidencePct = Math.min(100, totalApps * CONFIDENCE_PER_APPLICATION);
        String confidenceNote = totalApps == 0
                ? "No tracked applications yet — these numbers lean entirely on this job's ATS score, not your own history."
                : "Based on your own history across " + totalApps + " tracked application" + (totalApps == 1 ? "" : "s") + ".";

        Integer expectedResponseDays = computeMedianResponseDays(pastApplications);

        List<String> recommendations = buildRecommendations(
                match, hasReferralContact, job.getCompany(), resumeMatchPct, confidencePct);

        return new InterviewPredictionResponse(
                interviewProbability, responseProbability, expectedResponseDays,
                difficultyScore, confidencePct, confidenceNote, recommendations
        );
    }

    private long countInStages(List<Application> applications, List<Application.Stage> stages) {
        return applications.stream().filter(a -> stages.contains(a.getStage())).count();
    }

    /** Median days between applying and the first recorded stage change, across past applications that got one. */
    private Integer computeMedianResponseDays(List<Application> applications) {
        List<Long> responseDurationsDays = new ArrayList<>();

        for (Application app : applications) {
            List<ApplicationEvent> events = applicationEventRepository
                    .findByApplicationIdAndEventTypeOrderByCreatedAtDesc(app.getId(), "STAGE_CHANGED");
            if (events.isEmpty()) continue;

            ApplicationEvent firstStageChange = events.get(events.size() - 1); // list is DESC, last = earliest
            long days = Duration.between(app.getAppliedAt(), firstStageChange.getCreatedAt()).toDays();
            if (days >= 0) responseDurationsDays.add(days);
        }

        if (responseDurationsDays.isEmpty()) return null;

        Collections.sort(responseDurationsDays);
        int mid = responseDurationsDays.size() / 2;
        long median = responseDurationsDays.size() % 2 == 0
                ? Math.round((responseDurationsDays.get(mid - 1) + responseDurationsDays.get(mid)) / 2.0)
                : responseDurationsDays.get(mid);
        return (int) median;
    }

    private List<String> buildRecommendations(JobMatch match, boolean hasReferralContact, String company,
                                               double resumeMatchPct, int confidencePct) {
        List<String> recommendations = new ArrayList<>();

        if (match.getMissingSkills() != null && !match.getMissingSkills().isEmpty()) {
            recommendations.add("Add these keywords if genuinely applicable: "
                    + String.join(", ", match.getMissingSkills().subList(0, Math.min(3, match.getMissingSkills().size()))));
        }
        if (resumeMatchPct < 70) {
            recommendations.add("Tailor your resume for this role — resume match is only " + Math.round(resumeMatchPct) + "%");
        }
        if (!hasReferralContact) {
            recommendations.add("No contact on file at " + company + " — a referral would meaningfully help here");
        }
        if (confidencePct < 30) {
            recommendations.add("Track more applications to make these predictions reflect your actual outcomes, not just this job's ATS score");
        }
        if (recommendations.isEmpty()) {
            recommendations.add("This one looks strong across the board — no specific gaps detected");
        }

        return recommendations;
    }

    private int clamp(int value) {
        return Math.max(0, Math.min(100, value));
    }
}
