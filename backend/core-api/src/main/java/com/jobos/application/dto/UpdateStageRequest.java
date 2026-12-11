package com.jobos.application.dto;

import com.jobos.application.entity.Application;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public record UpdateStageRequest(
        @NotNull Application.Stage stage,
        String note,
        BigDecimal salaryOffered // optional - most relevant when moving to OFFER, but not restricted to it
) {
}
