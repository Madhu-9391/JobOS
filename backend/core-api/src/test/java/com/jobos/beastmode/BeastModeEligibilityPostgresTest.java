package com.jobos.beastmode;

import com.jobos.application.entity.Application;
import com.jobos.jobs.controller.TargetTitleController;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import com.jobos.jobs.entity.JobMatch;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.entity.SavedJob;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.jobs.repository.JobMatchRepository;
import java.math.BigDecimal;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.jpa.repository.Query;
import static org.junit.jupiter.api.Assertions.assertEquals;

@EnabledIfEnvironmentVariable(named = "JOBOS_TEST_POSTGRES_URL", matches = ".+")
class BeastModeEligibilityPostgresTest {
    @Test
    void excludesSubmittedAttemptedAndBelowThresholdMatches() throws Exception {
        String url = System.getenv("JOBOS_TEST_POSTGRES_URL");
        String schema = "jobos_test_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(url); var sql = connection.createStatement()) {
            sql.execute("create schema " + schema);
            sql.execute("set search_path to " + schema);
            sql.execute("create table users (id uuid primary key)");
            try (var migration = getClass().getResourceAsStream("/db/migration/V42__user_target_titles.sql")) {
                sql.execute(new String(migration.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
            try (var factory = new Configuration().addAnnotatedClass(JobMatch.class).addAnnotatedClass(Application.class)
                    .addAnnotatedClass(Job.class).addAnnotatedClass(SavedJob.class)
                    .setProperty("hibernate.connection.url", url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema)
                    .setProperty("hibernate.default_schema", schema)
                    .setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
                 var session = factory.openSession()) {
                session.beginTransaction();
                UUID user = UUID.randomUUID();
                UUID eligible = null;
                for (int index = 0; index < 6; index++) {
                    Instant now = Instant.now();
                    Job posting = Job.builder().source("fixture").sourceJobId(String.valueOf(index))
                            .title(index == 3 ? "Junior Java Backend Developer" : "JavaScript Developer").company("Example").description("Java")
                            .ownerUserId(index == 5 ? UUID.randomUUID() : null)
                            .deadline(index == 4 ? java.time.LocalDate.now().minusDays(2) : null)
                            .applyUrl("https://example.com").scrapedAt(now).createdAt(now).updatedAt(now).build();
                    session.persist(posting);
                    UUID job = posting.getId();
                    session.persist(JobMatch.builder().userId(user).jobId(job).atsScore(index == 0 ? 49 : 50)
                            .resumeMatchPct(BigDecimal.ZERO).priority(JobMatch.Priority.RED).computedAt(Instant.now()).build());
                    var application = Application.builder().userId(user).jobId(job).stage(Application.Stage.PREPARED)
                            .lastActivityAt(Instant.now()).build();
                    if (index == 1) application.setStage(Application.Stage.APPLIED);
                    if (index == 2) application.setAutoSubmissionAttemptedAt(Instant.now());
                    if (index == 3) eligible = job;
                    session.persist(application);
                }
                var hql = JobMatchRepository.class.getMethod("findEligibleBeastModeCandidates", UUID.class,
                        JobMatch.Status.class, int.class).getAnnotation(Query.class).value();
                var jobs = session.createQuery(hql, JobMatch.class).setParameter("userId", user)
                        .setParameter("status", JobMatch.Status.NEW).setParameter("minAtsScore", 50)
                        .list().stream().map(JobMatch::getJobId).toList();
                assertEquals(List.of(eligible), jobs);
                UUID target = eligible;
                JobMatch preliminary = session.createQuery("from JobMatch where userId = :user and jobId = :job", JobMatch.class)
                        .setParameter("user", user).setParameter("job", target).getSingleResult();
                preliminary.setContextualRationale("PRELIMINARY: relevant fixture");
                assertEquals(List.of(target), session.createQuery(hql, JobMatch.class).setParameter("userId", user)
                        .setParameter("status", JobMatch.Status.NEW).setParameter("minAtsScore", 85)
                        .list().stream().map(JobMatch::getJobId).toList());
                preliminary.setContextualRationale(null);
                var catalogHql = JobRepository.class.getMethod("findCatalogForUser", UUID.class, String.class,
                        JobMatch.Priority.class, boolean.class, boolean.class, Integer.class, JobMatch.Status.class,
                        JobMatch.Status.class, org.springframework.data.domain.Pageable.class).getAnnotation(Query.class).value();
                var catalog = session.createQuery(catalogHql, Job.class).setParameter("userId", user)
                        .setParameter("search", "").setParameter("priority", null).setParameter("savedOnly", false)
                        .setParameter("includeHidden", false).setParameter("bookmarkedStatus", JobMatch.Status.BOOKMARKED)
                        .setParameter("hiddenStatus", JobMatch.Status.HIDDEN);
                assertEquals(3, catalog.setParameter("minAtsScore", 50).list().size());
                assertEquals(3, catalog.setParameter("minAtsScore", 0).list().size());
                sql.execute("insert into users values ('" + user + "')");
                var targets = new TargetTitleController(new JdbcTemplate(new DriverManagerDataSource(
                        url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema)));
                var auth = new UsernamePasswordAuthenticationToken(user, null);
                assertEquals(List.of(), targets.get(auth).titles());
                targets.save(auth, new TargetTitleController.Selection(List.of(" Java   Developer ", "java developer")));
                assertEquals(List.of("Java Developer"), targets.get(auth).titles());
                assertEquals(List.of(), targets.get(new UsernamePasswordAuthenticationToken(UUID.randomUUID(), null)).titles());
                assertEquals(List.of(eligible), catalog.list().stream().map(Job::getId).toList());
                var queued = session.createQuery(hql, JobMatch.class).setParameter("userId", user)
                        .setParameter("status", JobMatch.Status.NEW).setParameter("minAtsScore", 50);
                assertEquals(List.of(eligible), queued.list().stream().map(JobMatch::getJobId).toList());
                UUID runId = UUID.randomUUID();
                var claimed = queued.uniqueResult();
                claimed.setBeastModeRunId(runId);
                claimed.setStatus(JobMatch.Status.PROCESSING);
                session.flush();
                String releaseSql = JobMatchRepository.class.getMethod("releaseIneligibleClaim",
                        UUID.class, UUID.class, UUID.class, int.class).getAnnotation(Query.class).value();
                var release = session.createNativeMutationQuery(releaseSql).setParameter("userId", user)
                        .setParameter("jobId", eligible).setParameter("runId", runId).setParameter("minAtsScore", 50);
                assertEquals(0, release.executeUpdate());
                targets.save(auth, new TargetTitleController.Selection(List.of("Sales Manager")));
                assertEquals(1, release.executeUpdate());
                session.refresh(claimed);
                assertEquals(JobMatch.Status.NEW, claimed.getStatus());
                org.junit.jupiter.api.Assertions.assertNull(claimed.getBeastModeRunId());
                assertEquals(0, queued.list().size());
                assertEquals(0, catalog.list().size());
                targets.save(auth, new TargetTitleController.Selection(List.of()));
                assertEquals(3, catalog.list().size());
                session.getTransaction().commit();
            } finally {
                sql.execute("drop schema " + schema + " cascade");
            }
        }
    }
}
