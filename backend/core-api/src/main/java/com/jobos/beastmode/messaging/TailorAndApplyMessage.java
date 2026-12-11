package com.jobos.beastmode.messaging;

import java.util.UUID;

/**
 * The envelope shape follows the SAD §8 agent contract: taskId for idempotency, userId,
 * the actual payload (jobId + which beast-mode run this belongs to), and attempt tracking
 * (attempt count is handled by RabbitMQ's retry/DLX mechanism itself here rather than a
 * field on the message, since Spring AMQP's retry advice increments its own header).
 */
public record TailorAndApplyMessage(
        UUID taskId,
        UUID userId,
        UUID jobId,
        UUID beastModeRunId
) {
}
