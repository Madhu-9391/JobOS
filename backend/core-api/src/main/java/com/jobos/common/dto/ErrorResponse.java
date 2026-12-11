package com.jobos.common.dto;

import java.time.Instant;
import java.util.List;

public record ErrorResponse(
        String errorCode,
        String message,
        Instant timestamp,
        String path,
        List<FieldError> fieldErrors,
        String correlationId
) {
    public record FieldError(String field, String message) {
    }

    public static ErrorResponse of(String errorCode, String message, String path) {
        return of(errorCode, message, path, null);
    }

    public static ErrorResponse of(String errorCode, String message, String path, String correlationId) {
        return new ErrorResponse(errorCode, message, Instant.now(), path, List.of(), correlationId);
    }

    public static ErrorResponse ofFieldErrors(String path, List<FieldError> fieldErrors) {
        return ofFieldErrors(path, fieldErrors, null);
    }

    public static ErrorResponse ofFieldErrors(String path, List<FieldError> fieldErrors, String correlationId) {
        return new ErrorResponse("VALIDATION_FAILED", "Please correct the highlighted fields and try again.",
                Instant.now(), path, fieldErrors, correlationId);
    }
}
