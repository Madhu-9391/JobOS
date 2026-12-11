package com.jobos.jobs.service;

import com.jobos.jobs.dto.JobCatalogItem;
import com.jobos.jobs.entity.JobMatch;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Service;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.*;

/** Paginated, user-scoped catalog projection with exact total count in one statement. */
@Service
public class JobCatalogReadService {
    private final NamedParameterJdbcTemplate jdbc;
    public JobCatalogReadService(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Page<JobCatalogItem> list(UUID userId, String search, JobMatch.Priority priority,
            boolean savedOnly, boolean includeHidden, Integer minAtsScore, String sort,
            Sort.Direction direction, int page, int size) {
        String orderColumn = switch (sort) {
            case "scrapedAt" -> "scraped_at";
            case "company" -> "company";
            case "title" -> "title";
            default -> throw new IllegalArgumentException("Invalid sort");
        };
        var pageable = PageRequest.of(page,size,Sort.by(direction,sort).and(Sort.by("id")));
        var params = new MapSqlParameterSource()
            .addValue("userId",userId).addValue("search",search)
            .addValue("size",size).addValue("offset",pageable.getOffset());
        String filters = "";
        if (priority != null) {
            filters += " AND m.priority = :priority";
            params.addValue("priority",priority.name());
        }
        if (savedOnly) filters += " AND (s.id IS NOT NULL OR m.status='BOOKMARKED')";
        if (!includeHidden) filters += " AND (m.status IS NULL OR m.status<>'HIDDEN')";
        if (minAtsScore != null) {
            filters += " AND (m.id IS NULL OR m.ats_score >= :minScore OR m.contextual_rationale LIKE 'PRELIMINARY:%')";
            params.addValue("minScore",minAtsScore);
        }
        String order=orderColumn+" "+direction.name()+", id ASC";
        String finalOrder="p."+orderColumn+" "+direction.name()+", p.id ASC";
        String sql = """
            WITH preference AS MATERIALIZED (
                SELECT jobos_title_words(t.title) AS words
                FROM user_target_titles pref CROSS JOIN LATERAL unnest(pref.titles) AS t(title)
                WHERE pref.user_id=:userId
            ), eligible AS MATERIALIZED (
                SELECT j.id,j.title,j.company,j.scraped_at
                FROM jobs j
                LEFT JOIN job_matches m ON m.job_id=j.id AND m.user_id=:userId
                LEFT JOIN saved_jobs s ON s.job_id=j.id AND s.user_id=:userId
                WHERE (j.owner_user_id IS NULL OR j.owner_user_id=:userId)
                  AND j.closed_at IS NULL AND (j.deadline IS NULL OR j.deadline>=current_date)
                  AND ((j.owner_user_id=:userId AND j.company_watch_id IS NULL)
                       OR NOT EXISTS (SELECT 1 FROM preference)
                       OR EXISTS (SELECT 1 FROM preference pref WHERE jobos_title_words(j.title) @> pref.words))
                  AND (:search='' OR lower(j.title) LIKE lower(concat('%',:search,'%'))
                       OR lower(j.company) LIKE lower(concat('%',:search,'%'))
                       OR lower(coalesce(j.location,'')) LIKE lower(concat('%',:search,'%')))
            """ + filters + """
            ), page_ids AS (
                SELECT * FROM eligible ORDER BY
            """ + order + """
                LIMIT :size OFFSET :offset
            )
            SELECT totals.n, p.id AS job_id, j.title,j.company,j.location,j.remote_type,
                   j.salary_min,j.salary_max,j.apply_url,j.scraped_at,
                   m.id AS match_id,m.ats_score,m.keyword_score,m.semantic_score,m.fit_score,
                   m.contextual_score,m.contextual_rationale,
                   m.resume_match_pct,m.matched_skills,m.missing_skills,m.priority,m.status,
                   (s.id IS NOT NULL) AS saved
            FROM (SELECT count(*) n FROM eligible) totals
            LEFT JOIN page_ids p ON true
            LEFT JOIN jobs j ON j.id=p.id
            LEFT JOIN job_matches m ON m.job_id=p.id AND m.user_id=:userId
            LEFT JOIN saved_jobs s ON s.job_id=p.id AND s.user_id=:userId
            ORDER BY
            """ + finalOrder;
        return jdbc.query(sql,params,rs -> {
            long total=0;
            List<JobCatalogItem> items=new ArrayList<>();
            while(rs.next()){
                total=rs.getLong("n");
                UUID id=rs.getObject("job_id",UUID.class);
                if(id!=null)items.add(item(rs,id));
            }
            return new PageImpl<>(items,pageable,total);
        });
    }
    private static JobCatalogItem item(ResultSet r, UUID id) throws SQLException {
        UUID matchId=r.getObject("match_id",UUID.class);
        boolean saved=r.getBoolean("saved");
        var matchPct=r.getBigDecimal("resume_match_pct");
        return new JobCatalogItem(id,matchId,r.getString("title"),r.getString("company"),
            r.getString("location"),r.getString("remote_type"),r.getBigDecimal("salary_min"),
            r.getBigDecimal("salary_max"),r.getString("apply_url"),
            r.getObject("ats_score",Integer.class),r.getObject("keyword_score",Integer.class),
            r.getObject("semantic_score",Integer.class),r.getObject("fit_score",Integer.class),
            r.getObject("contextual_score",Integer.class),r.getString("contextual_rationale"),
            matchPct==null?null:matchPct.doubleValue(),skills(r,"matched_skills"),skills(r,"missing_skills"),
            r.getString("priority"),saved?"BOOKMARKED":Objects.requireNonNullElse(r.getString("status"),"NEW"),
            saved,matchId!=null,r.getObject("scraped_at",OffsetDateTime.class).toInstant());
    }
    private static List<String> skills(ResultSet r,String name) throws SQLException {
        var array=r.getArray(name);
        if(array==null)return List.of();
        try{return Arrays.asList((String[])array.getArray());}finally{array.free();}
    }
}
