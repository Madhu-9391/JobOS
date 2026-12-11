package com.jobos.common.ai;

import java.util.Objects;
import java.util.UUID;

/**
 * Who is asking, and for what. Every AiHub call carries one so routing can depend on the
 * caller (user-owned providers, privacy mode) - and so it works identically from request
 * threads, the scheduler, and the RabbitMQ agents, none of which share a request context.
 * A user is mandatory on purpose: an AI call with no owner would have no one's provider
 * settings, privacy choice, or quota to apply.
 */
public record AiCallContext(AiTaskType task, UUID userId) {

    public AiCallContext {
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(userId, "userId");
    }

    public static AiCallContext of(AiTaskType task, UUID userId) {
        return new AiCallContext(task, userId);
    }
}
