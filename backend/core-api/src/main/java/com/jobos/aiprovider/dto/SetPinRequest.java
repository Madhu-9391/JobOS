package com.jobos.aiprovider.dto;

import com.jobos.common.ai.AiTaskType;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

/** providerId null clears the pin, restoring the automatic best-available chain for that task. */
public record SetPinRequest(@NotNull AiTaskType task, UUID providerId,
                            @jakarta.validation.constraints.Size(max = 100) String modelId) {
    public SetPinRequest(AiTaskType task, UUID providerId) {
        this(task, providerId, null);
    }
}
