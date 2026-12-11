package com.jobos.application.repository;

import com.jobos.application.entity.Application;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ApplicationRepository extends JpaRepository<Application, UUID> {

    // Keep the visibility restriction in the LEFT JOIN so inaccessible jobs
    // retain their application record but never expose private metadata.
    @Query("""
            select new com.jobos.application.dto.ApplicationResponse(
                a.id, a.jobId, coalesce(j.title, 'Unknown'), coalesce(j.company, 'Unknown'),
                a.resumeId, cast(a.stage as string), a.salaryOffered, a.notes,
                a.appliedAt, a.lastActivityAt, a.followupEmail)
            from Application a left join Job j on j.id = a.jobId
                and (j.ownerUserId is null or j.ownerUserId = :userId)
            where a.userId = :userId and (:stage is null or a.stage = :stage)
            order by a.lastActivityAt desc
            """)
    List<com.jobos.application.dto.ApplicationResponse> findResponsesForUser(
            @Param("userId") UUID userId, @Param("stage") Application.Stage stage);

    long countByUserIdAndStageAndAppliedAtGreaterThanEqual(UUID userId, Application.Stage stage, java.time.Instant appliedAt);

    List<Application> findByUserIdOrderByLastActivityAtDesc(UUID userId);

    List<Application> findByUserIdAndStageOrderByLastActivityAtDesc(UUID userId, Application.Stage stage);

    Optional<Application> findByUserIdAndJobId(UUID userId, UUID jobId);

    /** A single winner may cross the external submission boundary. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE applications SET auto_submission_attempted_at = :now, last_activity_at = :now
             WHERE user_id = :userId AND job_id = :jobId AND stage = 'PREPARED'
               AND auto_submission_attempted_at IS NULL AND applied_at IS NULL
            """, nativeQuery = true)
    int claimAutomaticSubmission(@Param("userId") UUID userId, @Param("jobId") UUID jobId,
                                 @Param("now") Instant now);

    Optional<Application> findByIdAndUserId(UUID id, UUID userId);

    /** Candidates for follow-up reminders: still "open" (not offer/rejected/ghosted) and stale. */
    List<Application> findByLastActivityAtBeforeAndStageNotIn(Instant cutoff, List<Application.Stage> excludedStages);

    long countByUserId(UUID userId);

    long countByUserIdAndStage(UUID userId, Application.Stage stage);

    long countByUserIdAndStageNotIn(UUID userId, List<Application.Stage> excludedStages);
}
