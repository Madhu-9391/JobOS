package com.jobos.jobs.repository;

import com.jobos.jobs.entity.JobMatch;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface JobMatchRepository extends JpaRepository<JobMatch, UUID> {

    Optional<JobMatch> findByUserIdAndJobId(UUID userId, UUID jobId);

    List<JobMatch> findByUserIdAndStatusNotOrderByAtsScoreDesc(UUID userId, JobMatch.Status excludedStatus);

    List<JobMatch> findByUserIdOrderByAtsScoreDesc(UUID userId);

    List<JobMatch> findByUserIdAndJobIdIn(UUID userId, List<UUID> jobIds);

    boolean existsByUserIdAndJobId(UUID userId, UUID jobId);

    /**
     * Beast Mode candidates: scored at or above the user's threshold, still NEW (not
     * bookmarked/hidden/applied), and not already claimed by an in-flight run —
     * `beastModeRunId IS NULL` is what prevents a retried scheduler tick from double-queuing
     * the same job for tailoring.
     */
    @Query("""
            select m from JobMatch m
            where m.userId = :userId and m.status = :status
              and m.atsScore >= 50
              and (m.atsScore >= :minAtsScore or m.contextualRationale like 'PRELIMINARY:%')
              and m.beastModeRunId is null
              and exists (select j.id from Job j where j.id = m.jobId and (j.ownerUserId is null or j.ownerUserId = :userId)
                          and function('jobos_matches_target_title', :userId, j.title) = true
                          and j.closedAt is null and (j.deadline is null or j.deadline >= current_date))
              and not exists (select a.id from Application a where a.userId = m.userId and a.jobId = m.jobId
                              and (a.stage <> com.jobos.application.entity.Application$Stage.PREPARED
                                   or a.appliedAt is not null or a.autoSubmissionAttemptedAt is not null))
            order by case when m.contextualRationale like 'PRELIMINARY:%' then 1 else 0 end,
                     m.atsScore desc, m.id
            """)
    List<JobMatch> findEligibleBeastModeCandidates(
            @Param("userId") UUID userId, @Param("status") JobMatch.Status status, @Param("minAtsScore") int minAtsScore);

    /** A preliminary score only qualifies for contextual assessment while this worker owns the claim. */
    @Query("""
            select m from JobMatch m, Job j where m.userId = :userId and m.jobId = :jobId
              and m.beastModeRunId = :runId and m.beastModeProcessingStartedAt = :claimedAt
              and m.status = com.jobos.jobs.entity.JobMatch$Status.PROCESSING
              and m.atsScore >= 50 and m.contextualRationale like 'PRELIMINARY:%'
              and j.id = m.jobId and (j.ownerUserId is null or j.ownerUserId = :userId)
              and function('jobos_matches_target_title', :userId, j.title) = true
              and j.closedAt is null and (j.deadline is null or j.deadline >= current_date)
            """)
    Optional<JobMatch> findPreliminaryForBeastMode(@Param("userId") UUID userId, @Param("jobId") UUID jobId,
            @Param("runId") UUID runId, @Param("claimedAt") Instant claimedAt);

    /** Atomically claims one queue item. Only one consumer can move NEW to PROCESSING. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query(value = """
            UPDATE job_matches
               SET status = 'PROCESSING',
                   beast_mode_processing_started_at = :now,
                   beast_mode_side_effect_started = false,
                   beast_mode_processing_attempts = beast_mode_processing_attempts + 1
             WHERE user_id = :userId
               AND job_id = :jobId
               AND beast_mode_run_id = :runId
               AND status = 'NEW'
               AND EXISTS (SELECT 1 FROM beast_mode_runs r WHERE r.id = :runId AND r.user_id = :userId AND r.status = 'RUNNING')
            """, nativeQuery = true)
    int claimBeastModeWork(@Param("userId") UUID userId, @Param("jobId") UUID jobId,
                           @Param("runId") UUID runId, @Param("now") Instant now);

    @Modifying
    @Transactional
    @Query(value = """
            UPDATE job_matches m SET status = 'NEW', beast_mode_run_id = NULL, beast_mode_processing_started_at = NULL
            FROM jobs j WHERE j.id = m.job_id AND m.user_id = :userId AND m.job_id = :jobId
              AND m.beast_mode_run_id = :runId AND m.status = 'PROCESSING'
              AND (m.ats_score < :minAtsScore OR m.contextual_rationale LIKE 'PRELIMINARY:%' OR NOT jobos_matches_target_title(m.user_id, j.title)
                   OR j.closed_at IS NOT NULL OR (j.deadline IS NOT NULL AND j.deadline < CURRENT_DATE)
                   OR (j.owner_user_id IS NOT NULL AND j.owner_user_id <> m.user_id))
            """, nativeQuery = true)
    int releaseIneligibleClaim(@Param("userId") UUID userId, @Param("jobId") UUID jobId, @Param("runId") UUID runId, @Param("minAtsScore") int minAtsScore);

    /** Releases a failed attempt while retaining the run claim so RabbitMQ can retry it. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query(value = """
            UPDATE job_matches
               SET status = 'NEW', beast_mode_processing_started_at = NULL
             WHERE user_id = :userId AND job_id = :jobId
               AND beast_mode_run_id = :runId AND status = 'PROCESSING'
            """, nativeQuery = true)
    int releaseBeastModeWorkForRetry(@Param("userId") UUID userId, @Param("jobId") UUID jobId,
                                     @Param("runId") UUID runId);

    List<JobMatch> findByStatusAndBeastModeProcessingStartedAtBefore(JobMatch.Status status, Instant cutoff);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query(value = """
            UPDATE job_matches SET beast_mode_side_effect_started = true
             WHERE user_id = :userId AND job_id = :jobId AND beast_mode_run_id = :runId
               AND status = 'PROCESSING' AND beast_mode_processing_started_at = :claimedAt
            """, nativeQuery = true)
    int fenceSideEffects(@Param("userId") UUID userId, @Param("jobId") UUID jobId,
                         @Param("runId") UUID runId, @Param("claimedAt") Instant claimedAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query(value = """
            UPDATE job_matches SET status = 'NEW', beast_mode_processing_started_at = NULL
             WHERE id = :id AND status = 'PROCESSING' AND beast_mode_processing_started_at < :cutoff
               AND beast_mode_side_effect_started = false AND beast_mode_processing_attempts < 3
            """, nativeQuery = true)
    int recoverPreSideEffectClaim(@Param("id") UUID id, @Param("cutoff") Instant cutoff);

    /** An expired lease is ambiguous: never automatically replay external operations. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query(value = """
            UPDATE job_matches SET status = 'MANUAL_REVIEW', beast_mode_processing_started_at = NULL
             WHERE id = :id AND status = 'PROCESSING' AND beast_mode_processing_started_at < :cutoff
            """, nativeQuery = true)
    int quarantineStaleProcessing(@Param("id") UUID id, @Param("cutoff") Instant cutoff);

    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM job_matches m JOIN beast_mode_runs r ON r.id = m.beast_mode_run_id
             WHERE m.user_id = :userId AND m.job_id = :jobId AND m.beast_mode_run_id = :runId
               AND m.status = 'PROCESSING' AND r.status = 'RUNNING'
               AND m.beast_mode_processing_started_at = :claimedAt)
            """, nativeQuery = true)
    boolean ownsProcessingClaim(@Param("userId") UUID userId, @Param("jobId") UUID jobId,
                                @Param("runId") UUID runId, @Param("claimedAt") Instant claimedAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query(value = """
            UPDATE job_matches SET status = :status, beast_mode_processing_started_at = NULL
             WHERE user_id = :userId AND job_id = :jobId AND beast_mode_run_id = :runId
               AND status = 'PROCESSING' AND beast_mode_processing_started_at = :claimedAt
               AND (:status <> 'NEW' OR beast_mode_side_effect_started = false)
            """, nativeQuery = true)
    int finishProcessingClaim(@Param("userId") UUID userId, @Param("jobId") UUID jobId,
                              @Param("runId") UUID runId, @Param("claimedAt") Instant claimedAt,
                              @Param("status") String status);

    /** Persist an execution milestone only while the caller owns the current claim. */
    @Modifying
    @Transactional
    @Query(value = """
            INSERT INTO beast_workflow_events (run_id, user_id, job_id, attempt, stage)
            SELECT beast_mode_run_id, user_id, job_id, beast_mode_processing_attempts, :stage
            FROM job_matches WHERE user_id = :userId AND job_id = :jobId
              AND beast_mode_run_id = :runId AND status = 'PROCESSING'
              AND beast_mode_processing_started_at = :claimedAt
            ON CONFLICT (run_id, job_id, attempt, stage) DO NOTHING
            """, nativeQuery = true)
    int recordWorkflowStage(@Param("userId") UUID userId, @Param("jobId") UUID jobId,
                            @Param("runId") UUID runId, @Param("claimedAt") Instant claimedAt,
                            @Param("stage") String stage);

    /** Queue failure must never overwrite a worker claim made concurrently. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query(value = """
            UPDATE job_matches SET beast_mode_run_id = NULL, beast_mode_processing_started_at = NULL
            WHERE user_id = :userId AND job_id = :jobId AND beast_mode_run_id = :runId AND status = 'NEW'
            """, nativeQuery = true)
    int releaseQueuedClaim(@Param("userId") UUID userId, @Param("jobId") UUID jobId, @Param("runId") UUID runId);

    /** Used to detect when every job claimed by a Beast Mode run has finished processing. */
    long countByBeastModeRunIdAndStatusIn(UUID beastModeRunId, List<JobMatch.Status> statuses);
}
