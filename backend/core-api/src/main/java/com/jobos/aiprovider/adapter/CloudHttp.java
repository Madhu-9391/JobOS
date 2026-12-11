package com.jobos.aiprovider.adapter;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.aiprovider.adapter.CloudProviderException.Kind;
import com.jobos.aiprovider.config.AiCloudProperties;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The one place that talks HTTP to providers. Redirects are never followed (a provider response
 * must not be able to send this server somewhere else), responses are size-capped, and every
 * failure becomes a classified CloudProviderException whose message cannot contain the key.
 */
@Component
public class CloudHttp {

    private static final int MAX_RESPONSE_BYTES = 8 * 1024 * 1024;
    private static final int MAX_DETAIL_CHARS = 200;
    // Catches key-shaped strings (OpenAI/Anthropic "sk-", Groq "gsk_", Google "AIza") a provider might echo back.
    private static final Pattern SECRET_LOOKALIKE = Pattern.compile("(sk-|gsk_|AIza)[A-Za-z0-9_-]{8,}");

    private final HttpClient client;
    private final ObjectMapper mapper;
    private final AiCloudProperties properties;

    public CloudHttp(ObjectMapper mapper, AiCloudProperties properties) {
        this.mapper = mapper;
        this.properties = properties;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /**
     * @param secret the key used for this call, so it can be scrubbed from any error text
     * @param label  e.g. "OPENAI" - prefixes every error message
     */
    public JsonNode postJson(URI uri, Map<String, String> headers, JsonNode body, String secret, String label) {
        HttpRequest request;
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(Math.max(1, properties.getTimeoutSeconds())))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
            headers.forEach(builder::header);
            request = builder.build();
        } catch (JsonProcessingException e) {
            throw new CloudProviderException(Kind.INVALID_REQUEST, label + ": request body could not be built", e);
        } catch (IllegalArgumentException e) {
            // Deliberately no cause: header-validation messages could echo the offending value.
            throw new CloudProviderException(Kind.INVALID_REQUEST, label + ": request rejected - check the API key format");
        }

        try {
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            byte[] bytes;
            try (InputStream in = response.body()) {
                bytes = in.readNBytes(MAX_RESPONSE_BYTES + 1);
            }
            if (bytes.length > MAX_RESPONSE_BYTES) {
                throw new CloudProviderException(Kind.BAD_RESPONSE, label + ": response too large");
            }
            String text = new String(bytes, StandardCharsets.UTF_8);
            int status = response.statusCode();
            if (status / 100 != 2) {
                throw failure(status, text, secret, label);
            }
            try {
                return mapper.readTree(text);
            } catch (JsonProcessingException e) {
                throw new CloudProviderException(Kind.BAD_RESPONSE, label + ": returned a non-JSON response");
            }
        } catch (HttpTimeoutException e) {
            throw new CloudProviderException(Kind.TIMEOUT, label + ": timed out");
        } catch (IOException e) {
            throw new CloudProviderException(Kind.UNREACHABLE, label + ": could not be reached");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CloudProviderException(Kind.UNREACHABLE, label + ": call was interrupted");
        }
    }

    private CloudProviderException failure(int status, String body, String secret, String label) {
        Kind kind = switch (status) {
            case 401, 403 -> Kind.AUTH;
            case 402, 429 -> Kind.RATE_LIMIT;
            case 404 -> Kind.MODEL_UNAVAILABLE;
            case 400 -> Kind.INVALID_REQUEST;
            default -> Kind.PROVIDER_ERROR;
        };
        String what = switch (kind) {
            case AUTH -> "authentication failed - check the API key";
            case RATE_LIMIT -> "rate limited or out of quota";
            case MODEL_UNAVAILABLE -> "model not found or not available to this key";
            case INVALID_REQUEST -> "rejected the request";
            default -> "provider error";
        };
        String detail = redact(extractMessage(body), secret);
        return new CloudProviderException(kind,
                label + ": " + what + " (HTTP " + status + ")" + (detail.isEmpty() ? "" : " - " + detail));
    }

    /** Only the provider's structured error message is ever surfaced - never the raw body. */
    private String extractMessage(String body) {
        try {
            JsonNode root = mapper.readTree(body);
            JsonNode error = root.path("error");
            if (error.path("message").isTextual()) {
                return error.path("message").asText();
            }
            if (error.isTextual()) {
                return error.asText();
            }
            if (root.path("message").isTextual()) {
                return root.path("message").asText();
            }
        } catch (Exception ignored) {
            // not JSON: say nothing rather than echo it
        }
        return "";
    }

    private static String redact(String text, String secret) {
        String result = text;
        if (secret != null && !secret.isEmpty()) {
            result = result.replace(secret, "[redacted]");
        }
        result = SECRET_LOOKALIKE.matcher(result).replaceAll("[redacted]").replaceAll("\\s+", " ").trim();
        return result.length() > MAX_DETAIL_CHARS ? result.substring(0, MAX_DETAIL_CHARS) + "..." : result;
    }
}
