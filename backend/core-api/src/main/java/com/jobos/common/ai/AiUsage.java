package com.jobos.common.ai;

/** Token counts a provider reports for one call. Providers that report none use NONE. */
public record AiUsage(long promptTokens, long completionTokens) {

    public static final AiUsage NONE = new AiUsage(0, 0);

    public long totalTokens() {
        return promptTokens + completionTokens;
    }
}
