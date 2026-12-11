package com.jobos.beastmode.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.jobos.beastmode.entity.BeastModeRun;
import com.jobos.beastmode.messaging.TailorAndApplyMessage;
import com.jobos.common.messaging.RabbitMqConfig;
import com.jobos.jobs.entity.JobMatch;
import com.jobos.jobs.repository.JobMatchRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

/**
 * Publishes committed Beast Mode work items and waits for RabbitMQ confirms before marking
 * an outbox event published. A bounded retry policy prevents a broker outage or bad route
 * from retaining job claims forever.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class BeastModeOutboxPublisher {

    static final int MAX_PUBLISH_ATTEMPTS = 8;
    private static final int CONFIRM_TIMEOUT_SECONDS = 3;

    private final BeastModeOutboxRepository repository;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final JobMatchRepository jobMatchRepository;
    private final com.jobos.beastmode.service.BeastModeRunProgressService runProgressService;

    @Scheduled(fixedDelayString = "${jobos.beast-mode.outbox-interval-ms:2000}", initialDelay = 5000)
    @Transactional
    public void publishPending() {
        for (BeastModeOutboxEvent event : repository.lockPendingForPublish(Instant.now())) {
            TailorAndApplyMessage workItem = null;
            try {
                if (!"RESUME_TAILOR_REQUESTED".equals(event.getEventType())) {
                    throw new IllegalStateException("Unsupported outbox event type");
                }
                workItem = objectMapper.readValue(event.getPayload(), TailorAndApplyMessage.class);
                CorrelationData correlation = new CorrelationData(event.getId().toString());
                rabbitTemplate.convertAndSend(
                        RabbitMqConfig.AGENTS_EXCHANGE,
                        RabbitMqConfig.RESUME_TAILOR_ROUTING_KEY,
                        workItem,
                        correlation);

                CorrelationData.Confirm confirm = correlation.getFuture()
                        .get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                ReturnedMessage returned = correlation.getReturned();
                if (!confirm.isAck()) {
                    throw new IllegalStateException("RabbitMQ negatively confirmed the publish");
                }
                if (returned != null) {
                    throw new IllegalStateException("RabbitMQ could not route the published message");
                }

                event.setPublishedAt(Instant.now());
                event.setLastError(null);
                log.debug("Beast Mode outbox event {} confirmed by RabbitMQ", event.getId());
            } catch (Exception e) {
                int attempts = event.getAttempts() + 1;
                event.setAttempts(attempts);
                if (attempts >= MAX_PUBLISH_ATTEMPTS) {
                    event.setDeadLetteredAt(Instant.now());
                    event.setLastError("RabbitMQ publish was not confirmed after " + MAX_PUBLISH_ATTEMPTS + " attempts; job claim released.");
                    releaseFailedWorkItem(workItem, event.getLastError());
                    log.error("Beast Mode outbox event {} exhausted {} publish attempts ({})",
                            event.getId(), attempts, e.getClass().getSimpleName());
                } else {
                    long delaySeconds = Math.min(300, 2L << Math.min(attempts, 7));
                    event.setNextAttemptAt(Instant.now().plusSeconds(delaySeconds));
                    event.setLastError("Publish attempt " + attempts + " was not confirmed (" + e.getClass().getSimpleName() + ").");
                    log.warn("Beast Mode outbox event {} publish attempt {} failed; retrying later ({})",
                            event.getId(), attempts, e.getClass().getSimpleName());
                }
                repository.save(event);
                // Stop after the first failed publish. The current batch was selected with
                // FOR UPDATE SKIP LOCKED and this method is transactional; continuing would
                // retain row locks while performing more network calls. The event is now
                // scheduled for a later tick, and other rows are untouched for the next tick.
                return;
            }
            repository.save(event);
        }
    }

    private void releaseFailedWorkItem(TailorAndApplyMessage message, String reason) {
        if (message == null) return;
        int released = jobMatchRepository.releaseQueuedClaim(message.userId(), message.jobId(), message.beastModeRunId());
        if (released != 1) return; // Already claimed or completed; publish outcome was ambiguous.
        runProgressService.decrementJobsQueued(message.beastModeRunId());
        runProgressService.appendError(message.beastModeRunId(), message.jobId(), reason);
        runProgressService.completeIfFinished(message.beastModeRunId());
    }
}
