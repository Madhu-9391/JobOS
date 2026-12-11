package com.jobos.common.ai;

/**
 * What a provider returns: the value plus the usage it reported. Only AiHub sees this -
 * business services still receive the plain value, so adding usage tracking never touches
 * them again.
 */
public record AiResult<T>(T value, AiUsage usage) {

    public static <T> AiResult<T> of(T value) {
        return new AiResult<>(value, AiUsage.NONE);
    }
}
