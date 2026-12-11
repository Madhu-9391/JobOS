package com.jobos.discovery.apify;

/** A failed call to Apify, classified. The message can never contain the token or a raw response body. */
public class ApifyException extends RuntimeException {

    public enum Kind {
        AUTH,              // token rejected
        QUOTA,             // out of credit, or rate limited
        NOT_FOUND,         // actor or run does not exist (or is not visible to this token)
        INVALID_REQUEST,   // Apify refused the input
        TIMEOUT,
        UNREACHABLE,
        PROVIDER_ERROR,    // 5xx and anything unclassified
        BAD_RESPONSE       // 200 but not what the API promises
    }

    private final Kind kind;

    public ApifyException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind getKind() {
        return kind;
    }
}
