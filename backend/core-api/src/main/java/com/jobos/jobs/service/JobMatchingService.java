package com.jobos.jobs.service;

import com.jobos.jobs.dto.AtsScoreResult;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.entity.JobMatch;
import com.jobos.jobs.repository.JobMatchRepository;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class JobMatchingService {

    private final AtsScoringService atsScoringService;
    private static final int SCORING_BATCH_SIZE = 50;

    private final JobRepository jobRepository;
    private final JobMatchRepository jobMatchRepository;
    private final ResumeRepository resumeRepository;

    @Transactional(readOnly = true)
    public boolean hasActiveMasterResume(UUID userId) {
        return resumeRepository.findFirstByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(userId, Resume.Type.MASTER)
                .isPresent();
    }

    @Transactional
    public int scoreNewJobsForUser(UUID userId) {
        return scoreJobs(userId, false);
    }

    @Async("jobScoringTaskExecutor")
    @Transactional
    public void scoreNewJobsForUserInBackground(UUID userId) {
        try {
            scoreNewJobsForUser(userId);
        } catch (RuntimeException e) {
            log.warn("Background job scoring failed for user {}: {}", userId, e.getMessage());
        }
    }

    @Transactional
    public int rescoreJobsForUser(UUID userId) {
        return scoreJobs(userId, true);
    }

    private int scoreJobs(UUID userId, boolean forceRefresh) {
        Resume masterResume = resumeRepository
                .findTopByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(userId, Resume.Type.MASTER)
                .orElse(null);

        if (masterResume == null) {
            log.info("Skipping scoring for user {} — no master resume uploaded yet", userId);
            return 0;
        }

        int scored = 0;
        List<Job> batch;
        UUID previousFirst = null;

        boolean embeddingRestored = false; // embedding repair is separate from catalog availability; never block the backlog on it.
        Instant cutoff = forceRefresh || embeddingRestored
                ? Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS) : masterResume.getCreatedAt();
        while (!(batch = jobRepository.findVisibleJobsDueForScoring(userId, cutoff, PageRequest.of(0, SCORING_BATCH_SIZE))).isEmpty()) {
            if (batch.get(0).getId().equals(previousFirst)) {
                // The same job came back after being "scored": stop rather than loop forever.
                log.warn("Scoring made no progress for user {} on job {} - stopping", userId, previousFirst);
                break;
            }
            previousFirst = batch.get(0).getId();
            var existing = jobMatchRepository.findByUserIdAndJobIdIn(userId, batch.stream().map(Job::getId).toList())
                    .stream().collect(java.util.stream.Collectors.toMap(JobMatch::getJobId, m -> m));
            for (Job job : batch) {
                JobMatch match = existing.get(job.getId());
                if (match == null) match = JobMatch.builder().userId(userId).jobId(job.getId()).build();
                saveScore(match, masterResume, job, atsScoringService.preliminary(masterResume, job));
                scored++;
            }
        }

        log.info("Scored {} jobs for user {}", scored, userId);
        return scored;
    }

    /** A separate bounded refinement transaction, never called on the catalog's critical path. */
    @Transactional
    public int refineOneForUser(UUID userId) {
        var resume = resumeRepository.findTopByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(userId, Resume.Type.MASTER).orElse(null);
        if (resume == null) return 0;
        var jobs = jobRepository.findPreliminaryJobsForRefinement(userId, Instant.now().minusSeconds(300),
                resume.getCreatedAt(), PageRequest.of(0, 1));
        if (jobs.isEmpty()) return 0;
        Job job = jobs.getFirst();
        JobMatch match = jobMatchRepository.findByUserIdAndJobId(userId, job.getId()).orElse(null);
        if (match == null || match.getContextualRationale() == null
                || !match.getContextualRationale().startsWith(PreliminaryAtsScoring.PREFIX)) return 0;
        return refineMatch(match, resume, job) ? 1 : 0;
    }

    public enum Assessment { NOT_REQUIRED, COMPLETE, UNAVAILABLE }

    /** Runs inside the existing bounded queue, before tailoring can perform any work. */
    @Transactional
    public Assessment assessPreliminaryBeastModeMatch(UUID userId, UUID jobId, UUID runId, Instant claimedAt) {
        var preliminary = jobMatchRepository.findPreliminaryForBeastMode(userId, jobId, runId, claimedAt);
        if (preliminary.isEmpty()) return Assessment.NOT_REQUIRED;

        var resume = resumeRepository.findTopByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(userId, Resume.Type.MASTER)
                .orElse(null);
        var job = jobRepository.findVisibleById(jobId, userId).orElse(null);
        if (resume == null || job == null) return Assessment.UNAVAILABLE;
        return refineMatch(preliminary.get(), resume, job) ? Assessment.COMPLETE : Assessment.UNAVAILABLE;
    }

    private boolean refineMatch(JobMatch match, Resume resume, Job job) {
        var result = atsScoringService.score(resume, job);
        saveScore(match, resume, job, result);
        return result.contextualRationale() == null || !result.contextualRationale().startsWith(PreliminaryAtsScoring.PREFIX);
    }

    private void saveScore(JobMatch match, Resume masterResume, Job job, AtsScoreResult result) {
        // Keep a prior full assessment if an outage prevents a better refresh, except when
        // it predates the active resume or the job update (stale evidence must not be reused).
        if (result.contextualRationale()!=null && result.contextualRationale().startsWith(PreliminaryAtsScoring.PREFIX)
                && match.getComputedAt()!=null && match.getContextualRationale()!=null
                && !match.getContextualRationale().startsWith(PreliminaryAtsScoring.PREFIX)
                && (masterResume.getCreatedAt()==null || !match.getComputedAt().isBefore(masterResume.getCreatedAt()))
                && (job.getUpdatedAt()==null || !match.getComputedAt().isBefore(job.getUpdatedAt()))) {
            match.setComputedAt(Instant.now());
            jobMatchRepository.save(match);
            return;
        }
        match.setAtsScore(result.totalScore());
        match.setKeywordScore(result.keywordScore());
        match.setSemanticScore(result.semanticScore());
        match.setFitScore(result.fitScore());
        match.setContextualScore(result.contextualScore());
        match.setContextualRationale(result.contextualRationale());
        match.setResumeMatchPct(BigDecimal.valueOf(result.resumeMatchPct()));
        match.setMatchedSkills(result.matchedSkills());
        match.setMissingSkills(result.missingSkills());
        match.setPriority(JobMatch.Priority.valueOf(result.priority()));
        match.setComputedAt(Instant.now());

        jobMatchRepository.save(match);
    }
}
