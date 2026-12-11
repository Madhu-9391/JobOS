package com.jobos.analytics;

import com.jobos.analytics.dto.DashboardResponse;
import com.jobos.analytics.service.AnalyticsService;
import com.jobos.application.entity.Application;
import com.jobos.application.repository.ApplicationEventRepository;
import com.jobos.application.repository.ApplicationRepository;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobMatchRepository;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.referral.repository.ContactRepository;
import com.jobos.referral.repository.ReferralEmailRepository;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AnalyticsServiceTest {

    private ApplicationRepository applicationRepository;
    private JobRepository jobRepository;
    private ReferralEmailRepository referralEmailRepository;
    private AnalyticsService analyticsService;

    @BeforeEach
    void setUp() {
        applicationRepository = mock(ApplicationRepository.class);
        ApplicationEventRepository eventRepository = mock(ApplicationEventRepository.class);
        ResumeRepository resumeRepository = mock(ResumeRepository.class);
        referralEmailRepository = mock(ReferralEmailRepository.class);
        ContactRepository contactRepository = mock(ContactRepository.class);
        JobMatchRepository jobMatchRepository = mock(JobMatchRepository.class);
        jobRepository = mock(JobRepository.class);

        when(contactRepository.findByUserIdAndActiveTrueOrderByCreatedAtDesc(any())).thenReturn(List.of());
        when(jobMatchRepository.findByUserIdOrderByAtsScoreDesc(any())).thenReturn(List.of());
        when(resumeRepository.countByUserIdAndType(any(), any())).thenReturn(2L);

        analyticsService = new AnalyticsService(
                applicationRepository, eventRepository, resumeRepository, referralEmailRepository,
                contactRepository, jobMatchRepository, jobRepository
        );
    }

    private Application app(UUID userId, Application.Stage stage, String jobId) {
        return Application.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .jobId(UUID.fromString(jobId))
                .stage(stage)
                .appliedAt(Instant.now())
                .lastActivityAt(Instant.now())
                .build();
    }

    @Test
    void computesResponseRateAsPercentOfPastApplyStage() {
        UUID userId = UUID.randomUUID();
        String jobA = UUID.randomUUID().toString();
        String jobB = UUID.randomUUID().toString();
        String jobC = UUID.randomUUID().toString();
        String jobD = UUID.randomUUID().toString();

        // 4 applications: 2 responded (TECHNICAL, OFFER), 2 not (APPLIED, GHOSTED)
        List<Application> applications = List.of(
                app(userId, Application.Stage.APPLIED, jobA),
                app(userId, Application.Stage.TECHNICAL, jobB),
                app(userId, Application.Stage.OFFER, jobC),
                app(userId, Application.Stage.GHOSTED, jobD)
        );
        when(applicationRepository.findByUserIdOrderByLastActivityAtDesc(userId)).thenReturn(applications);
        when(jobRepository.findVisibleByIds(anyList(), eq(userId))).thenAnswer(invocation ->
                ((List<UUID>) invocation.getArgument(0)).stream()
                        .map(id -> Job.builder().id(id).company("Acme").build()).toList());

        DashboardResponse dashboard = analyticsService.buildDashboard(userId);

        assertEquals(4, dashboard.totalApplications());
        assertEquals(50.0, dashboard.responseRatePct()); // 2 of 4 responded
        assertEquals(1, dashboard.offers());
    }

    @Test
    void bulkJobReadPreservesTenantVisibilityAndReferralCounts() {
        UUID userId = UUID.randomUUID();
        UUID visible = UUID.randomUUID();
        UUID hidden = UUID.randomUUID();
        List<Application> apps = List.of(
                app(userId, Application.Stage.OA, visible.toString()),
                app(userId, Application.Stage.APPLIED, visible.toString()),
                app(userId, Application.Stage.OFFER, hidden.toString()));
        when(applicationRepository.findByUserIdOrderByLastActivityAtDesc(userId)).thenReturn(apps);
        when(jobRepository.findVisibleByIds(List.of(visible, hidden), userId))
                .thenReturn(List.of(Job.builder().id(visible).company("Acme").build()));
        when(referralEmailRepository.countOpenedForActiveContacts(userId)).thenReturn(7L);
        when(referralEmailRepository.countRecentForActiveContacts(eq(userId), any(Instant.class))).thenReturn(9L);
        var response = analyticsService.buildDashboard(userId);
        assertEquals(7, response.referralsOpened());
        assertEquals(9, response.lastSevenDays().referralsRequested());
        assertEquals(new DashboardResponse.CompanyInsight("Acme", 2, "OA"), response.companyInsights().get(0));
        assertEquals(new DashboardResponse.CompanyInsight("Unknown", 1, "OFFER"), response.companyInsights().get(1));
        verify(jobRepository).findVisibleByIds(List.of(visible, hidden), userId);
        verify(jobRepository, never()).findVisibleById(any(), any());
        verify(referralEmailRepository, never()).findByContactIdOrderByCreatedAtDesc(any());
    }

    @Test
    void returnsZeroResponseRateWhenNoApplications() {
        UUID userId = UUID.randomUUID();
        when(applicationRepository.findByUserIdOrderByLastActivityAtDesc(userId)).thenReturn(List.of());

        DashboardResponse dashboard = analyticsService.buildDashboard(userId);

        assertEquals(0, dashboard.totalApplications());
        assertEquals(0.0, dashboard.responseRatePct());
    }

    @Test
    void preparedApplicationsWithoutAppliedAtDoNotBreakDashboardAnalytics() {
        UUID userId = UUID.randomUUID();
        Application prepared = Application.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .jobId(UUID.randomUUID())
                .stage(Application.Stage.PREPARED)
                .appliedAt(null)
                .lastActivityAt(Instant.now())
                .build();
        when(applicationRepository.findByUserIdOrderByLastActivityAtDesc(userId)).thenReturn(List.of(prepared));

        DashboardResponse dashboard = analyticsService.buildDashboard(userId);

        assertEquals(1, dashboard.totalApplications());
        assertEquals(1L, dashboard.applicationsByStage().get("PREPARED"));
        assertEquals(0, dashboard.lastSevenDays().applicationsSubmitted());
    }
}
