package com.jobos.coverletter.service;

import com.jobos.common.exception.AuthException;
import com.jobos.common.messaging.RabbitMqConfig;
import com.jobos.coverletter.entity.CoverLetter;
import com.jobos.coverletter.messaging.GenerateCoverLetterMessage;
import com.jobos.coverletter.repository.CoverLetterRepository;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.application.entity.Application;
import com.jobos.application.repository.ApplicationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.UUID;

/**
 * Deliberately asynchronous end-to-end, unlike resume tailoring's synchronous controller
 * call: this returns a PENDING record immediately, and the frontend polls GET /{id} until it
 * flips to COMPLETE/FAILED. That's the more honest shape for a Module 13 "agent" — the
 * request-response cycle doesn't block on LLM latency, and if the API restarts mid-generation
 * the message is still sitting in the queue waiting to be picked back up.
 */
@Service
@RequiredArgsConstructor
public class CoverLetterService {

    private final CoverLetterRepository coverLetterRepository;
    private final JobRepository jobRepository;
    private final ApplicationRepository applicationRepository;
    private final RabbitTemplate rabbitTemplate;
    private final com.jobos.coverletter.messaging.CoverLetterAgentListener generator;

    /** Invoked outside the request transaction; waits for the committed generation result. */
    public void requireReady(UUID userId, UUID jobId, UUID letterId) {
        generator.handle(new GenerateCoverLetterMessage(UUID.randomUUID(), userId, jobId, letterId));
        CoverLetter letter = getOwned(userId, letterId);
        if (!jobId.equals(letter.getJobId()) || letter.getStatus() != CoverLetter.Status.COMPLETE
                || letter.getContent() == null || letter.getContent().isBlank() || letter.getPdfObjectKey() == null || letter.getPdfObjectKey().isBlank()) {
            throw new IllegalStateException("Cover letter content and PDF must be ready before automatic submission");
        }
    }

    @Transactional
    public CoverLetter requestGeneration(UUID userId, UUID jobId, UUID applicationId) {
        jobRepository.findVisibleById(jobId, userId)
                .orElseThrow(() -> new AuthException("JOB_NOT_FOUND", "Job not found"));
        if (applicationId != null) {
            Application application = applicationRepository.findByIdAndUserId(applicationId, userId)
                    .orElseThrow(() -> new AuthException("APPLICATION_NOT_FOUND", "Application not found"));
            if (!jobId.equals(application.getJobId())) {
                throw new AuthException("COVER_LETTER_APPLICATION_MISMATCH",
                        "The selected application does not belong to this job");
            }
        }

        CoverLetter coverLetter = CoverLetter.builder()
                .userId(userId)
                .jobId(jobId)
                .applicationId(applicationId)
                .status(CoverLetter.Status.PENDING)
                .createdAt(Instant.now())
                .build();
        coverLetter = coverLetterRepository.save(coverLetter);

        GenerateCoverLetterMessage message = new GenerateCoverLetterMessage(
                UUID.randomUUID(), userId, jobId, coverLetter.getId());

        publishAfterCommit(message);
        return coverLetter;
    }

    /** Beast Mode retries reuse an existing active/complete cover letter for the same application. */
    @Transactional
    public CoverLetter requestGenerationOnce(UUID userId, UUID jobId, UUID applicationId) {
        if (applicationId != null) {
            CoverLetter existing = coverLetterRepository.findFirstByApplicationIdOrderByCreatedAtDesc(applicationId)
                    .orElse(null);
            if (existing != null && existing.getStatus() != CoverLetter.Status.FAILED) {
                if (!existing.getUserId().equals(userId) || !existing.getJobId().equals(jobId)) {
                    throw new AuthException("COVER_LETTER_APPLICATION_MISMATCH", "Cover letter does not belong to this application");
                }
                if (existing.getStatus() == CoverLetter.Status.PENDING) {
                    // A previous publish can fail after the DB commit. Re-send the same work
                    // item; the consumer's row lock makes duplicate deliveries idempotent.
                    publishAfterCommit(new GenerateCoverLetterMessage(UUID.randomUUID(), userId, jobId, existing.getId()));
                }
                if (existing.getStatus() == CoverLetter.Status.PENDING || (existing.getContent() != null && !existing.getContent().isBlank() && existing.getPdfObjectKey() != null && !existing.getPdfObjectKey().isBlank())) return existing;
            }
        }
        return requestGeneration(userId, jobId, applicationId);
    }

    private void publishAfterCommit(GenerateCoverLetterMessage message) {
        Runnable publish = () -> rabbitTemplate.convertAndSend(
                RabbitMqConfig.AGENTS_EXCHANGE, RabbitMqConfig.COVER_LETTER_ROUTING_KEY, message);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { publish.run(); }
            });
        } else {
            publish.run();
        }
    }

    @Transactional(readOnly = true)
    public CoverLetter getOwned(UUID userId, UUID coverLetterId) {
        return coverLetterRepository.findByIdAndUserId(coverLetterId, userId)
                .orElseThrow(() -> new AuthException("COVER_LETTER_NOT_FOUND", "Cover letter not found"));
    }
}
