package com.jobos.analytics.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.analytics.dto.DashboardResponse;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

/** One consistent database snapshot; no entity hydration or per-row queries. */
@Service
public class AnalyticsReadService {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    public AnalyticsReadService(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc; this.mapper = mapper;
    }
    static final String SQL = """
        WITH a AS (
          SELECT a.id, a.stage, a.applied_at, a.last_activity_at, coalesce(j.company,'Unknown') company
          FROM applications a LEFT JOIN jobs j ON j.id=a.job_id
            AND (j.owner_user_id IS NULL OR j.owner_user_id=a.user_id)
          WHERE a.user_id=:userId
        ), app_stats AS (
          SELECT count(*) total,
            count(*) FILTER (WHERE stage IN ('OA','ASSIGNMENT','HR_ROUND','TECHNICAL','MANAGER_ROUND','OFFER')) responded,
            count(*) FILTER (WHERE stage='OFFER') offers,
            count(*) FILTER (WHERE applied_at > :cutoff) submitted,
            count(*) FILTER (WHERE stage IN ('HR_ROUND','TECHNICAL','MANAGER_ROUND') AND last_activity_at > :cutoff) interviews
          FROM a
        ), stages AS (SELECT stage,count(*) n FROM a GROUP BY stage),
        companies AS (
          SELECT company,count(*) n,(array_agg(stage ORDER BY last_activity_at DESC,id))[1] latest
          FROM a GROUP BY company
        ), refs AS (
          SELECT count(*) requested,
            count(*) FILTER (WHERE re.status IN ('SENT','DELIVERED','OPENED','REPLIED')) sent,
            count(*) FILTER (WHERE c.is_active AND re.status IN ('OPENED','REPLIED')) opened,
            count(*) FILTER (WHERE c.is_active AND re.created_at > :cutoff) recent
          FROM referral_emails re JOIN contacts c ON c.id=re.contact_id WHERE c.user_id=:userId
        ), ats AS (
          SELECT (computed_at AT TIME ZONE 'UTC')::date AS score_date, avg(ats_score) score,count(*) n
          FROM job_matches WHERE user_id=:userId GROUP BY 1
        )
        SELECT jsonb_build_object(
          'totalApplications', s.total,
          'applicationsByStage', coalesce((SELECT jsonb_object_agg(stage,n) FROM stages),'{}'::jsonb),
          'responseRatePct', CASE WHEN s.total=0 THEN 0 ELSE round(s.responded*100.0/s.total,1) END,
          'offers', s.offers,
          'resumeVersionsCreated', (SELECT count(*) FROM resumes WHERE user_id=:userId AND type='TAILORED'),
          'emailsSent', r.sent+(SELECT count(*) FROM application_events e JOIN a ON a.id=e.application_id WHERE e.event_type='FOLLOWUP_SENT'),
          'referralsRequested', r.requested,
          'referralsOpened', r.opened,
          'atsTrend', coalesce((SELECT jsonb_agg(jsonb_build_object('date',score_date,'avgAtsScore',round(score,1),'jobCount',n) ORDER BY score_date) FROM ats),'[]'::jsonb),
          'companyInsights', coalesce((SELECT jsonb_agg(jsonb_build_object('company',company,'applications',n,'latestStage',latest) ORDER BY n DESC,company) FROM companies),'[]'::jsonb),
          'lastSevenDays', jsonb_build_object('applicationsSubmitted',s.submitted,'referralsRequested',r.recent,'interviewsScheduled',s.interviews)
        )::text FROM app_stats s CROSS JOIN refs r
        """;
    public DashboardResponse buildDashboard(UUID userId) {
        String json = jdbc.queryForObject(SQL, Map.of("userId",userId,"cutoff",OffsetDateTime.now(ZoneOffset.UTC).minusDays(7)), String.class);
        try { return mapper.readValue(json, DashboardResponse.class); }
        catch (com.fasterxml.jackson.core.JsonProcessingException ex) { throw new IllegalStateException("Dashboard aggregation response invalid",ex); }
    }
}
