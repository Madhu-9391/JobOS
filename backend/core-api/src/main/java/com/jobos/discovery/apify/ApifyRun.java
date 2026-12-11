package com.jobos.discovery.apify;

/** The parts of an Apify actor run JobOS cares about. */
public record ApifyRun(String id, String status, String datasetId, Double costUsd, String message) {

    public boolean succeeded() {
        return "SUCCEEDED".equals(status);
    }

    /** Apify's terminal states. Note the spelling of TIMED-OUT. */
    public boolean isTerminal() {
        return succeeded() || "FAILED".equals(status) || "ABORTED".equals(status) || "TIMED-OUT".equals(status);
    }
}
