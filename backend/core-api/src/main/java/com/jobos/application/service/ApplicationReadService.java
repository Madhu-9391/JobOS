package com.jobos.application.service;

import com.jobos.application.dto.ApplicationResponse;
import com.jobos.application.entity.Application;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** A read-only, single-statement projection. Writes remain managed by the existing JPA service. */
@Service
public class ApplicationReadService {
    private static final String BASE = """
        SELECT a.id, a.job_id, coalesce(j.title,'Unknown') AS job_title,
               coalesce(j.company,'Unknown') AS company, a.resume_id, a.stage,
               a.salary_offered, a.notes, a.applied_at, a.last_activity_at, a.followup_email
        FROM applications a LEFT JOIN jobs j
          ON j.id = a.job_id AND (j.owner_user_id IS NULL OR j.owner_user_id = a.user_id)
        WHERE a.user_id = ?
        """;
    private static final String ORDER = " ORDER BY a.last_activity_at DESC";
    private static final RowMapper<ApplicationResponse> MAPPER = (rs, row) ->
        new ApplicationResponse(rs.getObject("id", UUID.class),
            rs.getObject("job_id", UUID.class), rs.getString("job_title"), rs.getString("company"),
            rs.getObject("resume_id", UUID.class), rs.getString("stage"),
            rs.getBigDecimal("salary_offered"), rs.getString("notes"),
            instant(rs, "applied_at"), instant(rs, "last_activity_at"), rs.getString("followup_email"));
    private final JdbcTemplate jdbc;
    public ApplicationReadService(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    public List<ApplicationResponse> list(UUID userId, Application.Stage stage) {
        return stage == null ? jdbc.query(BASE + ORDER, MAPPER, userId)
            : jdbc.query(BASE + " AND a.stage = ?" + ORDER, MAPPER, userId, stage.name());
    }
    // The version and every row are evaluated in one PostgreSQL MVCC statement.
    // An empty list still yields a version row, via the outer join.
    static final String SNAPSHOT = "pg_postmaster_start_time()::text || '|' || pg_current_snapshot()::text";
    public String currentVersion() {
        return jdbc.queryForObject("SELECT " + SNAPSHOT, String.class);
    }
    public record SnapshotList(String version, List<ApplicationResponse> rows) {}
    public SnapshotList snapshotList(UUID userId, Application.Stage stage) {
        String query = "SELECT v.cache_version, data.* FROM (SELECT " + SNAPSHOT
            + " AS cache_version) v LEFT JOIN (" + BASE
            + (stage == null ? "" : " AND a.stage = ?")
            + ") data ON true ORDER BY data.last_activity_at DESC";
        Object[] args = stage == null ? new Object[]{userId} : new Object[]{userId, stage.name()};
        return jdbc.query(query, rs -> {
            if (!rs.next()) throw new IllegalStateException("Snapshot query returned no version");
            String version = rs.getString("cache_version");
            var rows = new java.util.ArrayList<ApplicationResponse>();
            do {
                if (rs.getObject("id") != null) rows.add(MAPPER.mapRow(rs, rows.size()));
            } while (rs.next());
            return new SnapshotList(version, List.copyOf(rows));
        }, args);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
