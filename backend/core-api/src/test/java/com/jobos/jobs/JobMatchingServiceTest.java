package com.jobos.jobs;

import com.jobos.jobs.dto.AtsScoreResult;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.entity.JobMatch;
import com.jobos.jobs.repository.JobMatchRepository;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.jobs.service.AtsScoringService;
import com.jobos.jobs.service.JobMatchingService;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The service now asks the repository for "jobs this user can see and has not scored" a batch at a time.
 * The fake repository emulates that rule so these tests can check what the SERVICE does with it:
 * who it asks for, that it keeps going until nothing is left, and that it cannot loop forever.
 */
class JobMatchingServiceTest {

    private final UUID me = UUID.randomUUID();
    private final UUID someoneElse = UUID.randomUUID();
    private final List<Job> jobs = new ArrayList<>();
    private final List<JobMatch> matches = new ArrayList<>();
    private final List<UUID> askedFor = new ArrayList<>();
    private final List<UUID> scoredJobIds = new ArrayList<>();
    private boolean recordMatches = true;
    private Optional<Resume> masterResume = Optional.of(Resume.builder().id(UUID.randomUUID()).userId(me)
            .type(Resume.Type.MASTER).createdAt(Instant.EPOCH).build());

    private Job job(UUID owner) {
        Job job = Job.builder().id(UUID.randomUUID()).ownerUserId(owner).source("s").sourceJobId(UUID.randomUUID().toString())
                .title("t").company("c").description("d").applyUrl("https://x").scrapedAt(Instant.now()).build();
        jobs.add(job);
        return job;
    }

    private boolean scoredSince(UUID userId, Job job, Instant cutoff) {
        return matches.stream().anyMatch(m -> m.getUserId().equals(userId) && m.getJobId().equals(job.getId())
                && (cutoff == null || !m.getComputedAt().isBefore(cutoff)));
    }

    private <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{type}, (p, m, a) -> switch (m.getName()) {
            case "toString" -> type.getSimpleName();
            case "hashCode" -> 0;
            case "equals" -> p == a[0];
            default -> handler.invoke(p, m, a);
        }));
    }

    private JobMatchingService service() {
        JobRepository jobRepository = proxy(JobRepository.class, (p, m, a) -> {
            if (!m.getName().equals("findVisibleJobsDueForScoring")) throw new UnsupportedOperationException(m.getName());
            UUID userId = (UUID) a[0];
            askedFor.add(userId);
            return jobs.stream()
                    .filter(j -> j.getOwnerUserId() == null || j.getOwnerUserId().equals(userId))
                    .filter(j -> !scoredSince(userId, j, (Instant) a[1]))
                    .limit(((Pageable) a[2]).getPageSize())
                    .toList();
        });
        JobMatchRepository jobMatchRepository = proxy(JobMatchRepository.class, (p, m, a) -> {
            if (m.getName().equals("findByUserIdAndJobIdIn")) {
                return matches.stream().filter(match -> match.getUserId().equals(a[0])
                        && ((List<?>) a[1]).contains(match.getJobId())).toList();
            }
            if (!m.getName().equals("save")) throw new UnsupportedOperationException(m.getName());
            if (recordMatches && !matches.contains(a[0])) matches.add((JobMatch) a[0]);
            return a[0];
        });
        ResumeRepository resumeRepository = proxy(ResumeRepository.class, (p, m, a) -> {
            if (!m.getName().equals("findTopByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc")) throw new UnsupportedOperationException(m.getName());
            return masterResume;
        });
        AtsScoringService scoring = new AtsScoringService(null, null, null, null) {
            @Override
            public boolean restoreMissingEmbedding(Resume resume) {
                return false;
            }
            @Override
            public AtsScoreResult preliminary(Resume resume, Job job) {
                scoredJobIds.add(job.getId());
                return new AtsScoreResult(80, 80, 80, 80, 80.0, List.of("java"), List.of(), "GREEN");
            }
        };
        return new JobMatchingService(scoring, jobRepository, jobMatchRepository, resumeRepository);
    }

    @Test
    void scoresPublicJobsAndTheUsersOwnButNeverSomeoneElses() {
        Job publicJob = job(null);
        Job mine = job(me);
        Job theirs = job(someoneElse);

        int scored = service().scoreNewJobsForUser(me);

        assertEquals(2, scored);
        assertTrue(scoredJobIds.contains(publicJob.getId()));
        assertTrue(scoredJobIds.contains(mine.getId()));
        assertFalse(scoredJobIds.contains(theirs.getId()));
        assertEquals(2, matches.size());
    }

    @Test
    void keepsGoingUntilTheWholeBacklogIsScoredWithoutLoadingItAllAtOnce() {
        for (int i = 0; i < 120; i++) job(null);

        int scored = service().scoreNewJobsForUser(me);

        assertEquals(120, scored);
        assertEquals(4, askedFor.size());   // batches of 50, 50 and 20, then one empty answer to stop
    }

    @Test
    void jobsAlreadyScoredAreNotScoredAgain() {
        Job first = job(null);
        job(null);
        matches.add(JobMatch.builder().userId(me).jobId(first.getId()).computedAt(Instant.now()).build());

        int scored = service().scoreNewJobsForUser(me);

        assertEquals(1, scored);
        assertFalse(scoredJobIds.contains(first.getId()));
    }

    @Test
    void discoveryRefreshesAnExistingMatchAfterMasterResumeReplacement() {
        Job job = job(null);
        matches.add(JobMatch.builder().userId(me).jobId(job.getId()).computedAt(Instant.EPOCH).build());
        masterResume.orElseThrow().setCreatedAt(Instant.now().minusSeconds(1));
        assertEquals(1, service().scoreNewJobsForUser(me));
        assertEquals(0, service().scoreNewJobsForUser(me));
        assertEquals(80, matches.get(0).getAtsScore());
    }

    @Test
    void refreshUpdatesScoreWithoutReopeningAClaimedApplication() {
        Job job = job(me);
        UUID run = UUID.randomUUID();
        JobMatch prior = JobMatch.builder().userId(me).jobId(job.getId()).computedAt(Instant.EPOCH)
                .atsScore(23).status(JobMatch.Status.APPLIED).beastModeRunId(run).build();
        matches.add(prior);
        assertEquals(1, service().rescoreJobsForUser(me));
        assertEquals(1, matches.size());
        assertEquals(80, prior.getAtsScore());
        assertEquals(JobMatch.Status.APPLIED, prior.getStatus());
        assertEquals(run, prior.getBeastModeRunId());
    }

    @Test
    void theRepositoryIsAlwaysAskedAboutTheUserBeingScored() {
        job(null);

        service().scoreNewJobsForUser(me);

        assertFalse(askedFor.isEmpty());
        assertTrue(askedFor.stream().allMatch(me::equals));
    }

    @Test
    void withoutAMasterResumeNothingIsQueriedOrScored() {
        masterResume = Optional.empty();
        job(null);

        assertEquals(0, service().scoreNewJobsForUser(me));
        assertTrue(askedFor.isEmpty());
        assertTrue(scoredJobIds.isEmpty());
    }

    @Test
    void ifScoringMakesNoProgressItStopsInsteadOfLoopingForever() {
        recordMatches = false;   // the same jobs keep coming back as unscored
        for (int i = 0; i < 60; i++) job(null);

        int scored = service().scoreNewJobsForUser(me);

        assertEquals(50, scored);   // one batch, then the guard recognises the repeat and stops
        assertEquals(2, askedFor.size());
    }
}
