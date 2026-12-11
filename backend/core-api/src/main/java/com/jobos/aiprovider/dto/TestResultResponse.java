package com.jobos.aiprovider.dto;

import com.jobos.aiprovider.entity.UserAiProvider;

import java.time.Instant;

/** The outcome of a connection test. message is always safe to show: it can never contain the key. */
public record TestResultResponse(UserAiProvider.TestStatus status, String message, String model, Instant testedAt) {
}
