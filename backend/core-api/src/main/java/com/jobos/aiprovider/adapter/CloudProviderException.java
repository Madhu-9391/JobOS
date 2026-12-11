package com.jobos.aiprovider.adapter;

import com.jobos.common.ai.AiProvider;

/**
 * A failed call to a third-party provider, classified so the hub can walk down its fallback
 * chain and the test-connection endpoint can tell the user what is wrong. Messages never
 * contain the API key or any raw provider response body.
 */
public class CloudProviderException extends AiProvider.AiProviderException {

    public enum Kind {
        AUTH,               // bad / revoked key
        RATE_LIMIT,         // rate limited, or out of quota / credit
        MODEL_UNAVAILABLE,  // model doesn't exist or this key can't use it
        TIMEOUT,
        UNREACHABLE,
        PROVIDER_ERROR,     // 5xx and anything unclassified
        BAD_RESPONSE,       // 200 but unusable: empty, blocked, not JSON
        TRUNCATED,          // hit the output limit mid-answer
        INVALID_REQUEST
    }

    private final Kind kind;

    public CloudProviderException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public CloudProviderException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind getKind() {
        return kind;
    }

    @Override
    public boolean isProviderWide() {
        return kind == Kind.AUTH || kind == Kind.RATE_LIMIT || kind == Kind.UNREACHABLE;
    }
}
