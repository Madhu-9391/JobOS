package com.jobos.jobs.controller;

import com.jobos.common.exception.AuthException;
import com.jobos.jobs.dto.JobCatalogItem;
import com.jobos.jobs.dto.JobDetailResponse;
import com.jobos.jobs.dto.ManualJobRequest;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.entity.JobMatch;
import com.jobos.jobs.entity.SavedJob;
import com.jobos.jobs.repository.JobMatchRepository;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.jobs.repository.SavedJobRepository;
import com.jobos.jobs.service.IngestThrottle;
import com.jobos.jobs.service.JobIngestionService;
import com.jobos.jobs.service.JobMatchingService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/jobs")
@RequiredArgsConstructor
public class JobController {
    @org.springframework.beans.factory.annotation.Value("${jobos.performance.coalesce-reads:false}")
    private boolean coalesceReads;
    @org.springframework.beans.factory.annotation.Value("${jobos.jobs.sql-catalog.enabled:false}")
    private boolean sqlCatalogEnabled;
    @org.springframework.beans.factory.annotation.Autowired
    private com.jobos.jobs.service.JobCatalogReadService sqlCatalog;
    private record CatalogKey(UUID userId,String search,JobMatch.Priority priority,boolean savedOnly,boolean includeHidden,Integer minAtsScore,String sort,Sort.Direction direction,int page,int size) {}
    private record DetailKey(UUID userId,UUID jobId) {}
    private final com.jobos.common.performance.ReadCoalescer<CatalogKey,ResponseEntity<Page<JobCatalogItem>>> catalogReads = new com.jobos.common.performance.ReadCoalescer<>();
    private final com.jobos.common.performance.ReadCoalescer<DetailKey,ResponseEntity<JobDetailResponse>> detailReads = new com.jobos.common.performance.ReadCoalescer<>();

    private final JobRepository jobRepository;
    private final JobMatchRepository jobMatchRepository;
    private final SavedJobRepository savedJobRepository;
    private final JobMatchingService jobMatchingService;
    private final JobIngestionService jobIngestionService;
    private final IngestThrottle ingestThrottle;

    /** Returns visible jobs with an ATS score of at least the requested threshold; unscored jobs remain visible. */
    @GetMapping
    public ResponseEntity<Page<JobCatalogItem>> listJobs(
            Authentication authentication,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String priority,
            @RequestParam(required = false, defaultValue = "false") boolean savedOnly,
            @RequestParam(required = false, defaultValue = "false") boolean includeHidden,
            @RequestParam(required = false, defaultValue = "50") Integer minAtsScore,
            @RequestParam(required = false, defaultValue = "newest") String sort,
            @RequestParam(required = false, defaultValue = "desc") String direction,
            @RequestParam(required = false, defaultValue = "0") int page,
            @RequestParam(required = false, defaultValue = "10") int size
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        if (page < 0 || size < 1 || size > 100) {
            throw new IllegalArgumentException("Page must be non-negative and size must be between 1 and 100.");
        }
        if (minAtsScore != null && (minAtsScore < 0 || minAtsScore > 100)) {
            throw new IllegalArgumentException("Minimum ATS score must be between 0 and 100.");
        }
        String normalizedSearch = search == null || search.isBlank() ? "" : search.trim();
        if (normalizedSearch.length() > 100) {
            throw new IllegalArgumentException("Search text cannot exceed 100 characters.");
        }
        JobMatch.Priority priorityFilter = parsePriority(priority);
        Sort.Direction sortDirection = "asc".equalsIgnoreCase(direction) ? Sort.Direction.ASC
                : "desc".equalsIgnoreCase(direction) ? Sort.Direction.DESC
                : null;
        if (sortDirection == null) {
            throw new IllegalArgumentException("Sort direction must be 'asc' or 'desc'.");
        }
        String sortProperty = switch (sort.toLowerCase(java.util.Locale.ROOT)) {
            case "newest" -> "scrapedAt";
            case "company" -> "company";
            case "title" -> "title";
            default -> throw new IllegalArgumentException("Sort must be 'newest', 'company', or 'title'.");
        };
        var key = new CatalogKey(userId,normalizedSearch,priorityFilter,savedOnly,includeHidden,minAtsScore,sortProperty,sortDirection,page,size);
        return coalesceReads ? catalogReads.read(key,() -> readCatalog(key)) : readCatalog(key);
    }
    private ResponseEntity<Page<JobCatalogItem>> readCatalog(CatalogKey key) {
        if (sqlCatalogEnabled) return ResponseEntity.ok(sqlCatalog.list(key.userId(),key.search(),key.priority(),
                key.savedOnly(),key.includeHidden(),key.minAtsScore(),key.sort(),key.direction(),key.page(),key.size()));
        UUID userId=key.userId();
        String normalizedSearch=key.search();
        JobMatch.Priority priorityFilter=key.priority();
        boolean savedOnly=key.savedOnly(), includeHidden=key.includeHidden();
        Integer minAtsScore=key.minAtsScore();
        String sortProperty=key.sort();
        Sort.Direction sortDirection=key.direction();
        int page=key.page(), size=key.size();
        Page<Job> jobs = jobRepository.findCatalogForUser(
                userId,
                normalizedSearch,
                priorityFilter,
                savedOnly,
                includeHidden,
                minAtsScore,
                JobMatch.Status.BOOKMARKED,
                JobMatch.Status.HIDDEN,
                PageRequest.of(page, size, Sort.by(sortDirection, sortProperty).and(Sort.by("id"))));
        if (jobs.isEmpty()) {
            return ResponseEntity.ok(jobs.map(job -> JobCatalogItem.from(job, null, false)));
        }

        List<UUID> jobIds = jobs.getContent().stream().map(Job::getId).toList();
        Map<UUID, JobMatch> matchesByJob = new HashMap<>();
        jobMatchRepository.findByUserIdAndJobIdIn(userId, jobIds)
                .forEach(match -> matchesByJob.put(match.getJobId(), match));
        Set<UUID> savedJobIds = new HashSet<>();
        savedJobRepository.findByUserIdAndJobIdIn(userId, jobIds)
                .forEach(saved -> savedJobIds.add(saved.getJobId()));
        Page<JobCatalogItem> response = jobs.map(job ->
                JobCatalogItem.from(job, matchesByJob.get(job.getId()), savedJobIds.contains(job.getId())));
        return ResponseEntity.ok(response);
    }

    @GetMapping("/{jobId}")
    public ResponseEntity<JobDetailResponse> getJob(Authentication authentication, @PathVariable UUID jobId) {
        UUID userId = (UUID) authentication.getPrincipal();
        var key = new DetailKey(userId,jobId);
        return coalesceReads ? detailReads.read(key,() -> readDetail(userId,jobId)) : readDetail(userId,jobId);
    }
    private ResponseEntity<JobDetailResponse> readDetail(UUID userId,UUID jobId) {
        Job job = jobRepository.findVisibleById(jobId, userId)
                .orElseThrow(() -> new AuthException("JOB_NOT_FOUND", "Job not found."));
        return ResponseEntity.ok(JobDetailResponse.from(job));
    }

    @PutMapping("/{jobId}/saved")
    @Transactional
    public ResponseEntity<Void> saveJob(Authentication authentication, @PathVariable UUID jobId) {
        UUID userId = (UUID) authentication.getPrincipal();
        Job job = jobRepository.findVisibleById(jobId, userId)
                .orElseThrow(() -> new AuthException("JOB_NOT_FOUND", "Job not found."));
        savedJobRepository.findByUserIdAndJobId(userId, jobId).orElseGet(() ->
                savedJobRepository.save(SavedJob.builder().userId(userId).jobId(job.getId()).build()));
        jobMatchRepository.findByUserIdAndJobId(userId, jobId)
                .filter(match -> match.getStatus() == JobMatch.Status.NEW)
                .ifPresent(match -> {
                    match.setStatus(JobMatch.Status.BOOKMARKED);
                    jobMatchRepository.save(match);
                });
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{jobId}/saved")
    @Transactional
    public ResponseEntity<Void> unsaveJob(Authentication authentication, @PathVariable UUID jobId) {
        UUID userId = (UUID) authentication.getPrincipal();
        jobRepository.findVisibleById(jobId, userId)
                .orElseThrow(() -> new AuthException("JOB_NOT_FOUND", "Job not found."));
        savedJobRepository.deleteByUserIdAndJobId(userId, jobId);
        jobMatchRepository.findByUserIdAndJobId(userId, jobId)
                .filter(match -> match.getStatus() == JobMatch.Status.BOOKMARKED)
                .ifPresent(match -> {
                    match.setStatus(JobMatch.Status.NEW);
                    jobMatchRepository.save(match);
                });
        return ResponseEntity.noContent().build();
    }

    /** Refreshes visible jobs against the user's current master resume. */
    @PostMapping("/rescore")
    public ResponseEntity<Map<String, Integer>> rescore(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        int scored = jobMatchingService.rescoreJobsForUser(userId);
        return ResponseEntity.ok(Map.of("scored", scored));
    }

    /** Manually trigger an ingestion cycle (normally handled by the scheduler). */
    @PostMapping("/ingest")
    public ResponseEntity<Map<String, Integer>> ingest(Authentication authentication) {
        ingestThrottle.checkAllowed((UUID) authentication.getPrincipal());
        int inserted = jobIngestionService.ingestAll();
        int scored = jobMatchingService.scoreNewJobsForUser((UUID) authentication.getPrincipal());
        return ResponseEntity.ok(Map.of("inserted", inserted, "scored", scored));
    }

    /** Paste in a job description manually (e.g. from a LinkedIn posting) instead of scraping it. */
    @PostMapping("/manual")
    public ResponseEntity<Job> addManualJob(Authentication authentication, @Valid @RequestBody ManualJobRequest request) {
        UUID userId = (UUID) authentication.getPrincipal();
        Job job = jobIngestionService.ingestManual(userId,
                request.title(), request.company(), request.description(), request.applyUrl());
        jobMatchingService.scoreNewJobsForUserInBackground(userId);
        return ResponseEntity.ok(job);
    }

    @PostMapping("/linkedin")
    public ResponseEntity<JobDetailResponse> importLinkedInPosting(Authentication authentication,
            @Valid @RequestBody LinkedInPostingRequest input) {
        UUID userId = (UUID) authentication.getPrincipal();
        Job job = jobIngestionService.importLinkedInPosting(
                userId, input.title(), input.company(), input.description(), input.applyUrl());
        jobMatchingService.scoreNewJobsForUserInBackground(userId);
        return ResponseEntity.ok(JobDetailResponse.from(job));
    }

    public record LinkedInPostingRequest(
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 500) String title,
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 255) String company,
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 75000) String description,
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 1000) String applyUrl) {}

    @PatchMapping("/{matchId}/status")
    public ResponseEntity<Void> updateStatus(
            Authentication authentication,
            @PathVariable UUID matchId,
            @RequestParam JobMatch.Status status
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        if (status != JobMatch.Status.NEW && status != JobMatch.Status.HIDDEN) {
            throw new IllegalArgumentException("Status is managed by JobOS and cannot be changed through this endpoint.");
        }
        JobMatch match = jobMatchRepository.findById(matchId)
                .filter(m -> m.getUserId().equals(userId))
                .orElseThrow(() -> new IllegalArgumentException("Match not found"));
        if (match.getStatus() != status && match.getStatus() != JobMatch.Status.NEW
                && match.getStatus() != JobMatch.Status.HIDDEN) {
            throw new IllegalArgumentException("This job match is already being processed or tracked and cannot be reset.");
        }

        match.setStatus(status);
        match.setBeastModeProcessingStartedAt(null);
        jobMatchRepository.save(match);
        return ResponseEntity.noContent().build();
    }

    private JobMatch.Priority parsePriority(String priority) {
        if (priority == null || priority.isBlank()) return null;
        try {
            return JobMatch.Priority.valueOf(priority.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Priority must be GREEN, YELLOW, or RED.");
        }
    }
}
