package com.jobos.beastmode.service;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.jobos.beastmode.entity.BeastModeRun;
import com.jobos.beastmode.repository.BeastModeRunRepository;
import com.jobos.jobs.entity.JobMatch;
import com.jobos.jobs.repository.JobMatchRepository;
import com.jobos.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class BeastModeRunProgressService {

    private final BeastModeRunRepository runRepository;
    private final JobMatchRepository jobMatchRepository;
    private final NotificationService notificationService;

    @Transactional
    public void decrementJobsQueued(UUID runId) {
        runRepository.findByIdForUpdate(runId).ifPresent(run ->
                run.setJobsQueuedForTailoring(Math.max(0, run.getJobsQueuedForTailoring() - 1)));
    }

    @Transactional
    public void incrementApplicationsCreated(UUID runId) {
        runRepository.findByIdForUpdate(runId).ifPresent(run -> run.setApplicationsCreated(run.getApplicationsCreated() + 1));
    }

    @Transactional
    public void incrementApplicationsSubmitted(UUID runId) {
        runRepository.findByIdForUpdate(runId).ifPresent(run -> run.setApplicationsSubmitted(run.getApplicationsSubmitted() + 1));
    }

    @Transactional
    public void incrementReferralsDrafted(UUID runId) {
        runRepository.findByIdForUpdate(runId).ifPresent(run -> run.setReferralsDrafted(run.getReferralsDrafted() + 1));
    }

    @Transactional
    public void appendError(UUID runId, UUID jobId, String message) {
        runRepository.findByIdForUpdate(runId).ifPresent(run -> {
            JsonNodeFactory factory = JsonNodeFactory.instance;
            ArrayNode errors = run.getErrors() != null && run.getErrors().isArray()
                    ? (ArrayNode) run.getErrors() : factory.arrayNode();
            errors.add(factory.objectNode()
                    .put("jobId", jobId.toString())
                    .put("error", message == null ? "Processing failed" : message)
                    .put("at", Instant.now().toString()));
            run.setErrors(errors);
        });
    }

    @Transactional
    public void completeIfFinished(UUID runId) {
        BeastModeRun run = runRepository.findByIdForUpdate(runId).orElse(null);
        if (run == null || run.getStatus() != BeastModeRun.Status.RUNNING) return;
        long pending = jobMatchRepository.countByBeastModeRunIdAndStatusIn(
                runId, List.of(JobMatch.Status.NEW, JobMatch.Status.PROCESSING));
        if (pending != 0) return;

        boolean hasErrors = run.getErrors() != null && !run.getErrors().isEmpty();
        boolean failed = hasErrors
                && run.getApplicationsCreated() == 0 && run.getApplicationsSubmitted() == 0
                && run.getReferralsDrafted() == 0;
        run.setStatus(failed ? BeastModeRun.Status.FAILED : hasErrors ? BeastModeRun.Status.PARTIALLY_COMPLETED : BeastModeRun.Status.COMPLETED);
        run.setFinishedAt(Instant.now());
        String body = run.getApplicationsCreated() + " application packet(s) created. "
                + run.getApplicationsSubmitted() + " application(s) were confirmed submitted. "
                + run.getReferralsDrafted() + " referral message(s) generated. "
                + (run.getErrors() != null && run.getErrors().isArray() && run.getErrors().size() > 0
                    ? "Some jobs need review; see run details." : "All queued jobs finished without reported errors.");
        notifyAfterCommit(run.getUserId(), failed ? "BEAST_MODE_FAILED" : hasErrors ? "BEAST_MODE_PARTIAL" : "BEAST_MODE_COMPLETE",
                failed ? "Beast Mode run failed" : hasErrors ? "Beast Mode finished with errors" : "Beast Mode run finished", body);
    }

    private void notifyAfterCommit(UUID userId, String type, String title, String body) {
        Runnable send = () -> {
            try {
                notificationService.create(userId, type, title, body, "/beast-mode");
            } catch (RuntimeException notificationFailure) {
                log.warn("Beast Mode notification {} could not be saved", type);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { send.run(); }
            });
        } else {
            send.run();
        }
    }

}
