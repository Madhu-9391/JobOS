package com.jobos.analytics.service;

import com.jobos.analytics.dto.DashboardResponse;
import com.jobos.application.entity.Application;
import com.jobos.application.repository.ApplicationEventRepository;
import com.jobos.application.repository.ApplicationRepository;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.entity.JobMatch;
import com.jobos.jobs.repository.JobMatchRepository;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.referral.entity.ReferralEmail;
import com.jobos.referral.repository.ContactRepository;
import com.jobos.referral.repository.ReferralEmailRepository;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AnalyticsService {

    private static final List<Application.Stage> RESPONDED_STAGES = List.of(
            Application.Stage.OA, Application.Stage.ASSIGNMENT, Application.Stage.HR_ROUND,
            Application.Stage.TECHNICAL, Application.Stage.MANAGER_ROUND, Application.Stage.OFFER
    );
    private static final List<Application.Stage> INTERVIEW_STAGES = List.of(
            Application.Stage.HR_ROUND, Application.Stage.TECHNICAL, Application.Stage.MANAGER_ROUND
    );

    private final ApplicationRepository applicationRepository;
    private final ApplicationEventRepository applicationEventRepository;
    private final ResumeRepository resumeRepository;
    private final ReferralEmailRepository referralEmailRepository;
    private final ContactRepository contactRepository;
    private final JobMatchRepository jobMatchRepository;
    private final JobRepository jobRepository;

    @Transactional(readOnly = true)
    public DashboardResponse buildDashboard(UUID userId) {
        List<Application> applications = applicationRepository.findByUserIdOrderByLastActivityAtDesc(userId);

        Map<String, Long> byStage = applications.stream()
                .collect(Collectors.groupingBy(a -> a.getStage().name(), Collectors.counting()));

        long responded = applications.stream()
                .filter(a -> RESPONDED_STAGES.contains(a.getStage()))
                .count();
        double responseRate = applications.isEmpty() ? 0.0 : (responded * 100.0) / applications.size();

        int offers = (int) applications.stream().filter(a -> a.getStage() == Application.Stage.OFFER).count();

        int resumeVersions = (int) resumeRepository.countByUserIdAndType(userId, Resume.Type.TAILORED);

        long followUpsSent = applicationEventRepository.countByUserIdAndEventType(userId, "FOLLOWUP_SENT");
        long referralsSentCount = referralEmailRepository.countSentForUser(userId);
        int emailsSent = (int) (followUpsSent + referralsSentCount);

        int referralsRequested = (int) referralEmailRepository.countAllForUser(userId);
        int referralsOpened = countOpenedReferrals(userId);

        List<DashboardResponse.AtsTrendPoint> atsTrend = computeAtsTrend(userId);
        List<DashboardResponse.CompanyInsight> companyInsights = computeCompanyInsights(userId, applications);
        DashboardResponse.WeeklySummary weeklySummary = computeWeeklySummary(userId, applications);

        return new DashboardResponse(
                applications.size(), byStage, round1(responseRate), offers, resumeVersions,
                emailsSent, referralsRequested, referralsOpened, atsTrend, companyInsights, weeklySummary
        );
    }

    private int countOpenedReferrals(UUID userId) {
        return (int) referralEmailRepository.countOpenedForActiveContacts(userId);
    }

    private List<DashboardResponse.AtsTrendPoint> computeAtsTrend(UUID userId) {
        List<JobMatch> matches = jobMatchRepository.findByUserIdOrderByAtsScoreDesc(userId);
        DateTimeFormatter dayFormat = DateTimeFormatter.ISO_LOCAL_DATE;

        Map<String, List<Integer>> byDay = new TreeMap<>();
        for (JobMatch match : matches) {
            String day = LocalDate.ofInstant(match.getComputedAt(), ZoneOffset.UTC).format(dayFormat);
            byDay.computeIfAbsent(day, k -> new ArrayList<>()).add(match.getAtsScore());
        }

        return byDay.entrySet().stream()
                .map(e -> new DashboardResponse.AtsTrendPoint(
                        e.getKey(),
                        round1(e.getValue().stream().mapToInt(Integer::intValue).average().orElse(0)),
                        e.getValue().size()
                ))
                .toList();
    }

    private List<DashboardResponse.CompanyInsight> computeCompanyInsights(UUID userId, List<Application> applications) {
        Map<UUID, String> companyByJob = new HashMap<>();
        List<UUID> ids = applications.stream().map(Application::getJobId).distinct().toList();
        for (int i = 0; i < ids.size(); i += 500) {
            for (Job job : jobRepository.findVisibleByIds(ids.subList(i, Math.min(i + 500, ids.size())), userId)) {
                companyByJob.put(job.getId(), job.getCompany());
            }
        }
        Map<String, List<Application>> byCompany = applications.stream()
                .collect(Collectors.groupingBy(a -> companyByJob.getOrDefault(a.getJobId(), "Unknown")));

        return byCompany.entrySet().stream()
                .map(e -> new DashboardResponse.CompanyInsight(
                        e.getKey(),
                        e.getValue().size(),
                        e.getValue().get(0).getStage().name() // most recent (list is already ordered by lastActivityAt desc)
                ))
                .sorted(Comparator.comparingInt(DashboardResponse.CompanyInsight::applications).reversed())
                .toList();
    }

    private DashboardResponse.WeeklySummary computeWeeklySummary(UUID userId, List<Application> applications) {
        Instant sevenDaysAgo = Instant.now().minus(Duration.ofDays(7));

        int applicationsSubmitted = (int) applications.stream()
                .filter(a -> a.getAppliedAt() != null && a.getAppliedAt().isAfter(sevenDaysAgo))
                .count();

        int interviewsScheduled = (int) applications.stream()
                .filter(a -> INTERVIEW_STAGES.contains(a.getStage()) && a.getLastActivityAt().isAfter(sevenDaysAgo))
                .count();

        int referralsRequestedThisWeek = (int) referralEmailRepository.countRecentForActiveContacts(userId, sevenDaysAgo);

        return new DashboardResponse.WeeklySummary(applicationsSubmitted, referralsRequestedThisWeek, interviewsScheduled);
    }

    private double round1(double value) {
        return Math.round(value * 10) / 10.0;
    }
}
