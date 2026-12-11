package com.jobos.jobs.service;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.jobs.service.connector.JobSourceConnector;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class JobIngestionService {

    private final List<JobSourceConnector> connectors;
    private final JobRepository jobRepository;
    private final IngestionProperties ingestionProperties;
    private final com.jobos.common.metrics.MetricsService metricsService;

    /**
     * Pulls from every configured board across every connector, dedupes against what's
     * already stored (source + source_job_id is the natural key), and inserts only new
     * postings. Existing postings are left untouched here — re-scoring on update is a
     * follow-up refinement, not needed for correctness of new-job discovery.
     *
     * @return number of new jobs inserted
     */
    public int ingestAll() {
        int totalInserted = 0;

        for (JobSourceConnector connector : connectors) {
            List<String> boards = ingestionProperties.getBoards().getOrDefault(connector.sourceName(), List.of());
            for (String board : boards) {
                try {
                    totalInserted += ingestOne(connector, board);
                } catch (RuntimeException failure) {
                    log.warn("Failed to collect {} board {} ({})", connector.sourceName(), board,
                            failure.getClass().getSimpleName());
                }
            }
        }

        log.info("Ingestion cycle complete: {} new jobs inserted", totalInserted);
        return totalInserted;
    }

    private int ingestOne(JobSourceConnector connector, String board) {
        List<Job> fetched = connector.fetchJobs(board);
        int inserted = 0;

        for (Job job : fetched) {
            // Connector jobs are public (no owner), so only another public job can be their duplicate.
            boolean alreadyExists = jobRepository
                    .findBySourceAndSourceJobIdAndOwnerUserIdIsNull(job.getSource(), job.getSourceJobId())
                    .isPresent();

            if (!alreadyExists) {
                job.setFingerprint(JobFingerprint.of(job.getCompany(), job.getTitle(), job.getLocation()));
                jobRepository.save(job);
                metricsService.recordJobIngested(job.getSource());
                inserted++;
            }
        }

        log.info("{}/{}: fetched {}, inserted {} new", connector.sourceName(), board, fetched.size(), inserted);
        return inserted;
    }

    @Transactional
    public Job importLinkedInPosting(UUID userId, String title, String company, String description, String applyUrl) {
        var link = LinkedInJobLink.parse(applyUrl)
                .orElseThrow(() -> new IllegalArgumentException("Paste a LinkedIn job posting URL beginning with https://www.linkedin.com/jobs/view/."));
        jobRepository.insertLinkedInPosting(userId, link.postingId(), title.strip(), company.strip(), description,
                link.url(), JobFingerprint.of(company, title, null));
        return jobRepository.findBySourceAndSourceJobIdAndOwnerUserId("linkedin", link.postingId(), userId)
                .orElseThrow();
    }

    /**
     * Lets a user paste a JD manually (e.g. from LinkedIn). The job belongs to that user alone: it used to
     * be created with no owner, which made every pasted posting visible to - and scored for - every user.
     */
    public Job ingestManual(UUID ownerUserId, String title, String company, String description, String applyUrl) {
        Job job = Job.builder()
                .ownerUserId(ownerUserId)
                .fingerprint(JobFingerprint.of(company, title, null))
                .source("manual")
                .sourceJobId(java.util.UUID.randomUUID().toString())
                .title(title)
                .company(company)
                .description(description)
                .applyUrl(applyUrl)
                .rawJson(JsonNodeFactory.instance.objectNode())
                .scrapedAt(Instant.now())
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
        return jobRepository.save(job);
    }
}
