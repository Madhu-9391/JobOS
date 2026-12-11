package com.jobos.aiprovider.adapter;

import com.jobos.aiprovider.entity.ProviderType;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Everything one call needs: which provider, the plaintext key, and the model. Lives only for
 * the duration of a call chain and is never stored or logged - toString masks the key.
 * Formats are validated so neither can smuggle a header or alter a URL path.
 */
public record ProviderCall(ProviderType type, String apiKey, String model) {

    // Printable ASCII, no spaces: every real provider key looks like this, and a CR/LF can't sneak in.
    private static final Pattern KEY_FORMAT = Pattern.compile("[\\x21-\\x7E]{8,512}");
    private static final Pattern MODEL_FORMAT = Pattern.compile("[A-Za-z0-9._:/-]{1,100}");

    public ProviderCall {
        Objects.requireNonNull(type, "type");
        if (apiKey == null || !KEY_FORMAT.matcher(apiKey).matches()) {
            throw new IllegalArgumentException("API key has an invalid format");
        }
        if (model == null || !MODEL_FORMAT.matcher(model).matches()) {
            throw new IllegalArgumentException("Model id has an invalid format");
        }
    }

    @Override
    public String toString() {
        return "ProviderCall[" + type + ", model=" + model + ", apiKey=****]";
    }
}
