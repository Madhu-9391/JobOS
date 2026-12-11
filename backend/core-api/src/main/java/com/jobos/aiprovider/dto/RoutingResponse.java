package com.jobos.aiprovider.dto;

import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.common.ai.AiTaskType;

import java.util.UUID;

/** One task and the provider this user pinned for it (both null when the best-available chain applies). */
public record RoutingResponse(AiTaskType task, UUID providerId, ProviderType providerType, String modelId, boolean localOnly) {
    public RoutingResponse(AiTaskType task, UUID providerId, ProviderType providerType, String modelId) { this(task,providerId,providerType,modelId,false); }
    public RoutingResponse(AiTaskType task, UUID providerId, ProviderType providerType) {
        this(task, providerId, providerType, null,false);
    }
}
