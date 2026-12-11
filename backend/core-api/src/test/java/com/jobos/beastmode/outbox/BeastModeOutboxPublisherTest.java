package com.jobos.beastmode.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.jobos.beastmode.entity.BeastModeRun;
import com.jobos.beastmode.messaging.TailorAndApplyMessage;
import com.jobos.beastmode.repository.BeastModeRunRepository;
import com.jobos.common.messaging.RabbitMqConfig;
import com.jobos.jobs.entity.JobMatch;
import com.jobos.jobs.repository.JobMatchRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BeastModeOutboxPublisherTest {

    private BeastModeOutboxRepository outboxRepository;
    private RabbitTemplate rabbitTemplate;
    private JobMatchRepository jobMatchRepository;
    private BeastModeRunRepository runRepository;
    private ObjectMapper objectMapper;
    private BeastModeOutboxPublisher publisher;

    @BeforeEach
    void setUp() {
        outboxRepository = mock(BeastModeOutboxRepository.class);
        rabbitTemplate = mock(RabbitTemplate.class);
        jobMatchRepository = mock(JobMatchRepository.class);
        runRepository = mock(BeastModeRunRepository.class);
        objectMapper = new ObjectMapper();
        publisher = new BeastModeOutboxPublisher(outboxRepository, rabbitTemplate, objectMapper,
                jobMatchRepository, new com.jobos.beastmode.service.BeastModeRunProgressService(runRepository,
                        jobMatchRepository, mock(com.jobos.notification.service.NotificationService.class)));
    }

    @Test
    void marksOutboxEventPublishedOnlyAfterBrokerConfirmation() throws Exception {
        TailorAndApplyMessage message = message();
        BeastModeOutboxEvent event = event(message);
        when(outboxRepository.lockPendingForPublish(any())).thenReturn(List.of(event));
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(3);
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(eq(RabbitMqConfig.AGENTS_EXCHANGE),
                eq(RabbitMqConfig.RESUME_TAILOR_ROUTING_KEY), any(TailorAndApplyMessage.class), any(CorrelationData.class));

        publisher.publishPending();

        assertNotNull(event.getPublishedAt());
        assertNull(event.getDeadLetteredAt());
        assertEquals(0, event.getAttempts());
    }

    @Test
    void negativeBrokerConfirmationDoesNotMarkEventPublished() throws Exception {
        BeastModeOutboxEvent event = event(message());
        when(outboxRepository.lockPendingForPublish(any())).thenReturn(List.of(event));
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(3);
            correlation.getFuture().complete(new CorrelationData.Confirm(false, "broker nack"));
            return null;
        }).when(rabbitTemplate).convertAndSend(eq(RabbitMqConfig.AGENTS_EXCHANGE),
                eq(RabbitMqConfig.RESUME_TAILOR_ROUTING_KEY), any(TailorAndApplyMessage.class), any(CorrelationData.class));

        publisher.publishPending();

        assertNull(event.getPublishedAt());
        assertEquals(1, event.getAttempts());
        assertNotNull(event.getNextAttemptAt());
        assertNotNull(event.getLastError());
        verify(outboxRepository).save(event);
    }

    @Test
    void deadLettersOutboxAfterBoundedAttemptsAndReleasesTheClaim() throws Exception {
        TailorAndApplyMessage message = message();
        BeastModeOutboxEvent event = event(message);
        when(outboxRepository.lockPendingForPublish(any())).thenReturn(List.of(event));
        doThrow(new RuntimeException("broker offline"))
                .when(rabbitTemplate).convertAndSend(eq(RabbitMqConfig.AGENTS_EXCHANGE),
                        eq(RabbitMqConfig.RESUME_TAILOR_ROUTING_KEY), any(TailorAndApplyMessage.class), any(CorrelationData.class));

        UUID matchId = UUID.randomUUID();
        JobMatch match = JobMatch.builder().id(matchId).userId(message.userId()).jobId(message.jobId())
                .status(JobMatch.Status.NEW).beastModeRunId(message.beastModeRunId()).build();
        when(jobMatchRepository.releaseQueuedClaim(message.userId(), message.jobId(), message.beastModeRunId())).thenReturn(1);

        BeastModeRun run = BeastModeRun.builder().id(message.beastModeRunId()).userId(message.userId())
                .status(BeastModeRun.Status.RUNNING).errors(JsonNodeFactory.instance.arrayNode())
                .startedAt(Instant.now()).build();
        when(runRepository.findByIdForUpdate(message.beastModeRunId())).thenReturn(Optional.of(run));

        for (int i = 0; i < BeastModeOutboxPublisher.MAX_PUBLISH_ATTEMPTS; i++) {
            publisher.publishPending();
        }

        assertEquals(BeastModeOutboxPublisher.MAX_PUBLISH_ATTEMPTS, event.getAttempts());
        assertNotNull(event.getDeadLetteredAt());
        assertNull(event.getPublishedAt());
        verify(jobMatchRepository).releaseQueuedClaim(message.userId(), message.jobId(), message.beastModeRunId());
        assertEquals(BeastModeRun.Status.FAILED, run.getStatus());
        assertEquals(1, run.getErrors().size());
    }

    private TailorAndApplyMessage message() {
        return new TailorAndApplyMessage(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    }

    private BeastModeOutboxEvent event(TailorAndApplyMessage message) throws Exception {
        Instant now = Instant.now();
        return BeastModeOutboxEvent.builder().id(UUID.randomUUID()).eventType("RESUME_TAILOR_REQUESTED")
                .payload(objectMapper.writeValueAsString(message)).createdAt(now).nextAttemptAt(now).attempts(0).build();
    }
}
