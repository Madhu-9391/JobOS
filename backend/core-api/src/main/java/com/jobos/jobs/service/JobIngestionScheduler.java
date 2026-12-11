package com.jobos.jobs.service;

import com.jobos.auth.entity.User;
import com.jobos.auth.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class JobIngestionScheduler {

    private final JobIngestionService jobIngestionService;
    private final JobMatchingService jobMatchingService;
    private final UserRepository userRepository;

    @Scheduled(fixedDelayString = "${jobos.ingestion.interval-ms:3600000}", initialDelay = 30_000)
    public void scheduledIngestion() {
        log.info("Starting scheduled job ingestion cycle");
        try {
            int inserted = jobIngestionService.ingestAll();
            log.info("Scheduled ingestion completed: {} jobs inserted", inserted);
        } catch (Exception e) {
            log.error("Scheduled ingestion cycle failed", e);
        }
    }

    /**
     * Scoring is a separate bounded scheduler so ingestion never waits on LLM/embedding
     * latency. Every active user's visible, unscored jobs are matched to their master resume.
     */
    @Scheduled(fixedDelayString = "${jobos.scoring.interval-ms:300000}", initialDelay = 60_000)
    public void scoreNewJobsForUsers() {
        int pageNumber = 0;
        Page<User> page;
        do {
            page = userRepository.findByDeletedAtIsNull(PageRequest.of(pageNumber, 100));
            for (User user : page.getContent()) {
                try {
                    int scored = jobMatchingService.scoreNewJobsForUser(user.getId());
                    if (scored > 0) {
                        log.info("Automatically scored {} newly discovered jobs for user {}", scored, user.getId());
                    }
                } catch (Exception e) {
                    log.error("Automatic job scoring failed for user {}", user.getId(), e);
                }
            }
            pageNumber++;
        } while (page.hasNext());
    }

    @Scheduled(fixedDelayString = "${jobos.scoring.refinement-interval-ms:300000}", initialDelay = 120_000)
    public void refinePreliminaryScores() {
        int pageNumber = 0;
        Page<User> page;
        do {
            page = userRepository.findByDeletedAtIsNull(PageRequest.of(pageNumber, 100));
            for (User user : page.getContent()) {
                try {
                    int refined = jobMatchingService.refineOneForUser(user.getId());
                    if (refined > 0) log.info("Refined {} preliminary job score(s) for user {}", refined, user.getId());
                } catch (Exception e) {
                    log.warn("Deferred contextual scoring for user {} ({})", user.getId(), e.getClass().getSimpleName());
                }
            }
            pageNumber++;
        } while (page.hasNext());
    }
}
