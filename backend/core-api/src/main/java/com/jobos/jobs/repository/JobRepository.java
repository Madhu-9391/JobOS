package com.jobos.jobs.repository;

import com.jobos.jobs.entity.Job;
import com.jobos.jobs.entity.JobMatch;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Page;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface JobRepository extends JpaRepository<Job, UUID> {

    List<Job> findByCompanyWatchId(UUID companyWatchId);

    /** A public posting (no owner), as the job-board connectors produce. */
    Optional<Job> findBySourceAndSourceJobIdAndOwnerUserIdIsNull(String source, String sourceJobId);

    @Modifying
    @Query(value = """
            INSERT INTO jobs (owner_user_id, source, source_job_id, title, company, description,
                              apply_url, fingerprint, scraped_at, created_at, updated_at)
            VALUES (:userId, 'linkedin', :postingId, :title, :company, :description,
                    :url, :fingerprint, now(), now(), now())
            ON CONFLICT (owner_user_id, source, source_job_id) WHERE owner_user_id IS NOT NULL DO NOTHING
            """, nativeQuery = true)
    void insertLinkedInPosting(@Param("userId") UUID userId, @Param("postingId") String postingId,
            @Param("title") String title, @Param("company") String company, @Param("description") String description,
            @Param("url") String url, @Param("fingerprint") String fingerprint);

    /** A job this particular user found through their own sources. */
    Optional<Job> findBySourceAndSourceJobIdAndOwnerUserId(String source, String sourceJobId, UUID ownerUserId);

    @Query("""
            select j from Job j
            where (j.ownerUserId is null or j.ownerUserId = :userId)
              and j.closedAt is null and (j.deadline is null or j.deadline >= current_date)
              and ((j.ownerUserId = :userId and j.companyWatchId is null) or function('jobos_matches_target_title', :userId, j.title) = true)
              and (:search = '' or
                   lower(j.title) like lower(concat('%', :search, '%')) or
                   lower(j.company) like lower(concat('%', :search, '%')) or
                   lower(coalesce(j.location, '')) like lower(concat('%', :search, '%')))
              and (:priority is null or exists (
                   select m.id from JobMatch m where m.userId = :userId and m.jobId = j.id and m.priority = :priority))
              and (:savedOnly = false or exists (
                   select s.id from SavedJob s where s.userId = :userId and s.jobId = j.id) or exists (
                   select m.id from JobMatch m where m.userId = :userId and m.jobId = j.id and m.status = :bookmarkedStatus))
              and (:includeHidden = true or not exists (
                   select m.id from JobMatch m where m.userId = :userId and m.jobId = j.id and m.status = :hiddenStatus))
               and (not exists (
                    select m.id from JobMatch m where m.userId = :userId and m.jobId = j.id)
                    or exists (
                    select m.id from JobMatch m where m.userId = :userId and m.jobId = j.id
                      and (:minAtsScore is null or m.atsScore >= :minAtsScore or m.contextualRationale like 'PRELIMINARY:%')))
            """)
    Page<Job> findCatalogForUser(
            @Param("userId") UUID userId,
            @Param("search") String search,
            @Param("priority") JobMatch.Priority priority,
            @Param("savedOnly") boolean savedOnly,
            @Param("includeHidden") boolean includeHidden,
            @Param("minAtsScore") Integer minAtsScore,
            @Param("bookmarkedStatus") JobMatch.Status bookmarkedStatus,
            @Param("hiddenStatus") JobMatch.Status hiddenStatus,
            Pageable pageable);

    @Query("""
            select j from Job j
            where j.id = :jobId and (j.ownerUserId is null or j.ownerUserId = :userId)
            """)
    Optional<Job> findVisibleById(@Param("jobId") UUID jobId, @Param("userId") UUID userId);

    @Query("""
            select j from Job j
            where j.id in :jobIds and (j.ownerUserId is null or j.ownerUserId = :userId)
            """)
    List<Job> findVisibleByIds(@Param("jobIds") List<UUID> jobIds, @Param("userId") UUID userId);

    /** Is this posting already visible to the user (public, or theirs), perhaps under a different source? */
    @Query("select count(j) from Job j where j.fingerprint = :fingerprint and (j.ownerUserId is null or j.ownerUserId = :userId)")
    long countVisibleByFingerprint(@Param("fingerprint") String fingerprint, @Param("userId") UUID userId);

    /** Finds visible jobs with a missing score or a score older than the posting or requested cutoff. */
    @Query("""
            select j from Job j
            where (j.ownerUserId is null or j.ownerUserId = :userId)
              and j.closedAt is null
              and not exists (select 1 from JobMatch m where m.userId = :userId and m.jobId = j.id
                              and m.computedAt >= :cutoff and m.computedAt >= j.updatedAt)
            order by j.scrapedAt desc, j.id
            """)
    List<Job> findVisibleJobsDueForScoring(@Param("userId") UUID userId,
                                                                                      @Param("cutoff") java.time.Instant cutoff, Pageable pageable);

    @Query("""
            select j from Job j, JobMatch m
            where m.userId = :userId and m.jobId = j.id
              and (j.ownerUserId is null or j.ownerUserId = :userId)
              and j.closedAt is null and (j.deadline is null or j.deadline >= current_date)
              and m.beastModeRunId is null
              and m.contextualRationale like 'PRELIMINARY:%'
              and m.computedAt <= :retryBefore
              and m.computedAt >= :resumeCreatedAt
              and m.computedAt >= j.updatedAt
            order by m.computedAt, j.id
            """)
    List<Job> findPreliminaryJobsForRefinement(@Param("userId") UUID userId,
            @Param("retryBefore") java.time.Instant retryBefore,
            @Param("resumeCreatedAt") java.time.Instant resumeCreatedAt, Pageable pageable);
}
