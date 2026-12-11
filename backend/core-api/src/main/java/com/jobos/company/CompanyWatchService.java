package com.jobos.company;

import com.jobos.discovery.normalize.UrlCanonicalizer;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.jobs.service.JobFingerprint;
import com.jobos.jobs.service.connector.JobSourceConnector;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class CompanyWatchService {
    public record Watch(UUID id, UUID userId, String company, String careerUrl, String boardUrl, String provider,
                        String boardKey, int intervalMinutes, boolean enabled, Instant nextSyncAt,
                        Instant claimedAt, Instant lastVerifiedAt, String lastError) {}
    private static final RowMapper<Watch> WATCH = (rs, row) -> new Watch(rs.getObject("id", UUID.class),
            rs.getObject("user_id", UUID.class), rs.getString("company"), rs.getString("career_url"),
            rs.getString("board_url"), rs.getString("provider"), rs.getString("board_key"),
            rs.getInt("interval_minutes"), rs.getBoolean("enabled"), rs.getTimestamp("next_sync_at").toInstant(),
            instant(rs.getTimestamp("claimed_at")), instant(rs.getTimestamp("last_verified_at")), rs.getString("last_error"));

    private final JdbcTemplate jdbc;
    private final JobRepository jobs;
    private final Map<String, JobSourceConnector> connectors;
    private final TransactionTemplate transaction;

    public CompanyWatchService(JdbcTemplate jdbc, JobRepository jobs, List<JobSourceConnector> connectors,
                               PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.connectors = connectors.stream().collect(Collectors.toMap(JobSourceConnector::sourceName, Function.identity()));
        this.transaction = new TransactionTemplate(transactions);
    }

    public List<Watch> list(UUID userId) {
        return jdbc.query("SELECT * FROM company_watches WHERE user_id=? ORDER BY company, id", WATCH, userId);
    }

    @Transactional
    public Watch follow(UUID userId, String company, String careerUrl, String boardUrl, int intervalMinutes) {
        String career = CompanyBoardLink.canonicalHttps(careerUrl);
        String board = boardUrl == null || boardUrl.isBlank() ? null : CompanyBoardLink.canonicalHttps(boardUrl);
        var detected = CompanyBoardLink.detect(board == null ? career : board);
        if (board != null && detected.isEmpty()) throw new IllegalArgumentException("Enter a Greenhouse, Lever, or Ashby jobs board URL.");
        if (board == null && detected.isPresent()) board = career;
        jdbc.queryForObject("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(?::text, 0))",
                Integer.class, "company-watch:" + userId);
        if (jdbc.queryForObject("SELECT count(*) FROM company_watches WHERE user_id=?", Long.class, userId) >= 20) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You can follow up to 20 company career pages.");
        }
        try {
            return jdbc.queryForObject("""
                    INSERT INTO company_watches(user_id,company,career_url,board_url,provider,board_key,interval_minutes)
                    VALUES (?,?,?,?,?,?,?) RETURNING *
                    """, WATCH, userId, company.strip(), career, board, detected.map(CompanyBoardLink::provider).orElse(null),
                    detected.map(CompanyBoardLink::key).orElse(null), intervalMinutes);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You already follow this career page or jobs board.");
        }
    }

    public Watch configure(UUID userId, UUID id, boolean enabled, int intervalMinutes, String boardUrl) {
        if (boardUrl == null || boardUrl.isBlank()) {
            return requireWatch(jdbc.query("""
                    UPDATE company_watches SET enabled=?, interval_minutes=?,
                        next_sync_at=CASE WHEN claimed_at IS NOT NULL THEN next_sync_at
                            WHEN enabled=false AND ? THEN now()
                            ELSE LEAST(next_sync_at, now()+?*interval '1 minute') END
                    WHERE id=? AND user_id=? RETURNING *
                    """, WATCH, enabled, intervalMinutes, enabled, intervalMinutes, id, userId));
        }
        String url = CompanyBoardLink.canonicalHttps(boardUrl);
        var board = CompanyBoardLink.detect(url)
                .orElseThrow(() -> new IllegalArgumentException("Enter a Greenhouse, Lever, or Ashby jobs board URL."));
        try {
            return requireWatch(jdbc.query("""
                    UPDATE company_watches SET enabled=?, interval_minutes=?, board_url=?, provider=?, board_key=?, next_sync_at=now()
                    WHERE id=? AND user_id=? AND provider IS NULL RETURNING *
                    """, WATCH, enabled, intervalMinutes, url, board.provider(), board.key(), id, userId));
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You already follow this jobs board.");
        }
    }

    public void refresh(UUID userId, UUID id) {
        requireWatch(jdbc.query("SELECT * FROM company_watches WHERE id=? AND user_id=?", WATCH, id, userId));
        int queued = jdbc.update("""
                UPDATE company_watches SET next_sync_at=now()
                WHERE id=? AND user_id=? AND enabled AND provider IS NOT NULL AND
                    (claimed_at IS NULL OR claimed_at < now()-interval '10 minutes')
                    AND (last_attempt_at IS NULL OR last_attempt_at < now()-interval '5 minutes')
                """, id, userId);
        if (queued == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Enable a supported board and wait five minutes between refreshes.");
    }

    @Scheduled(fixedDelayString = "${jobos.company-watch.poll-ms:60000}", initialDelayString = "${jobos.company-watch.initial-delay-ms:30000}")
    public void collectDueBoards() {
        var due = jdbc.queryForList("""
                SELECT id FROM company_watches WHERE enabled AND provider IS NOT NULL AND next_sync_at<=now()
                ORDER BY next_sync_at, id LIMIT 10
                """, UUID.class);
        for (UUID id : due) refreshBoard(id);
    }

    private void refreshBoard(UUID id) {
        var claimed = jdbc.query("""
                UPDATE company_watches SET claimed_at=clock_timestamp(), last_attempt_at=now(),
                    next_sync_at=now()+interval '10 minutes'
                WHERE id=? AND enabled AND provider IS NOT NULL AND next_sync_at<=now() RETURNING *
                """, WATCH, id);
        if (claimed.isEmpty()) return;
        Watch watch = claimed.getFirst();
        try {
            List<Job> snapshot = connectors.get(watch.provider()).fetchJobs(watch.boardKey());
            transaction.executeWithoutResult(status -> reconcile(watch, snapshot));
        } catch (RuntimeException failure) {
            complete(watch, "The job board could not be verified. Previous listings were retained.", false);
        }
    }

    private void reconcile(Watch watch, List<Job> snapshot) {
        var current = jdbc.query("""
                SELECT * FROM company_watches WHERE id=? AND claimed_at=? FOR UPDATE
                """, WATCH, watch.id(), Timestamp.from(watch.claimedAt()));
        if (current.isEmpty()) return;
        if (!current.getFirst().enabled()) {
            complete(watch, null, false);
            return;
        }
        Set<String> seen = new HashSet<>();
        var previous = jobs.findByCompanyWatchId(watch.id()).stream()
                .collect(Collectors.toMap(Job::getSourceJobId, Function.identity()));
        Instant now = Instant.now();
        for (Job item : snapshot) {
            String sourceId = item.getSourceJobId();
            if (sourceId == null || sourceId.isBlank() || item.getTitle() == null || item.getTitle().isBlank()) {
                throw new IllegalStateException("Incomplete job board item");
            }
            String url = UrlCanonicalizer.canonical(item.getApplyUrl())
                    .filter(value -> value.startsWith("https://")).orElseThrow();
            String key = watch.id() + ":" + UUID.nameUUIDFromBytes(sourceId.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (!seen.add(key)) throw new IllegalStateException("Duplicate job in board snapshot");
            Job row = previous.get(key);
            if (row == null) {
                row = Job.builder().source("company:" + watch.provider()).sourceJobId(key)
                        .ownerUserId(watch.userId()).companyWatchId(watch.id()).createdAt(now).scrapedAt(now).build();
            }
            applySnapshot(row, item, watch.company(), url, now);
            jobs.save(row);
        }
        for (Job old : previous.values()) {
            if (!seen.contains(old.getSourceJobId()) && old.getClosedAt() == null) {
                old.setClosedAt(now);
                jobs.save(old);
            }
        }
        complete(watch, null, true);
    }

    private void applySnapshot(Job row, Job item, String company, String url, Instant now) {
        String title = clip(item.getTitle(), 500);
        String location = clip(item.getLocation(), 255);
        if (!Objects.equals(row.getTitle(), title) || !Objects.equals(row.getLocation(), location)
                || !Objects.equals(row.getDescription(), item.getDescription()) || !Objects.equals(row.getApplyUrl(), url)
                || !Objects.equals(row.getCompany(), company) || row.getRemoteType() != item.getRemoteType()
                || row.getClosedAt() != null) row.setUpdatedAt(now);
        row.setTitle(title);
        row.setLocation(location);
        row.setCompany(company);
        row.setDescription(item.getDescription());
        row.setApplyUrl(url);
        row.setRemoteType(item.getRemoteType());
        row.setFingerprint(JobFingerprint.of(company, title, location));
        row.setRawJson(item.getRawJson());
        row.setClosedAt(null);
        row.setLastVerifiedAt(now);
    }

    private void complete(Watch watch, String error, boolean verified) {
        jdbc.update("""
                UPDATE company_watches SET claimed_at=NULL,next_sync_at=now()+interval_minutes*interval '1 minute',
                    last_verified_at=CASE WHEN ? THEN now() ELSE last_verified_at END,last_error=?
                WHERE id=? AND claimed_at=?
                """, verified, error, watch.id(), Timestamp.from(watch.claimedAt()));
    }

    private static Watch requireWatch(List<Watch> matches) {
        return matches.stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Company watch is unavailable."));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static String clip(String text, int limit) {
        return text == null || text.length() <= limit ? text : text.substring(0, limit);
    }
}
