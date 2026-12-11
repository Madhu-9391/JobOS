package com.jobos.discovery.apify;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.discovery.apify.ApifyException.Kind;
import com.jobos.discovery.properties.ApifyProperties;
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
import java.util.regex.Pattern;

/**
 * The one place that talks HTTP to Apify. Same rules as the AI provider adapters: redirects are never
 * followed, responses are size-capped, the token travels only in the Authorization header, and every
 * failure becomes a classified ApifyException whose message cannot contain the token.
 */
@Component
public class ApifyHttp {

    private static final int MAX_RESPONSE_BYTES = 16 * 1024 * 1024;
    private static final int MAX_DETAIL_CHARS = 200;
    private static final Pattern TOKEN_LOOKALIKE = Pattern.compile("apify_api_[A-Za-z0-9]{8,}");

    private final HttpClient client;
    private final ObjectMapper mapper;
    private final ApifyProperties properties;

    public ApifyHttp(ObjectMapper mapper, ApifyProperties properties) {
        this.mapper = mapper;
        this.properties = properties;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /** @param pathAndQuery e.g. "/v2/users/me" - always appended to the configured base URL, never a caller-supplied host */
    public JsonNode send(String method, String pathAndQuery, String token, JsonNode body) {
        HttpRequest request;
        try {
            URI uri = URI.create(properties.getBaseUrl().replaceAll("/+$", "") + pathAndQuery);
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(Math.max(1, properties.getTimeoutSeconds())))
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "application/json");
            if (body == null) {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            } else {
                builder.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
            }
            request = builder.build();
        } catch (JsonProcessingException e) {
            throw new ApifyException(Kind.INVALID_REQUEST, "Apify: the request body could not be built");
        } catch (IllegalArgumentException e) {
            // Deliberately no cause: header-validation messages could echo the offending value.
            throw new ApifyException(Kind.INVALID_REQUEST, "Apify: request rejected - check the token format");
        }

        try {
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            byte[] bytes;
            try (InputStream in = response.body()) {
                bytes = in.readNBytes(MAX_RESPONSE_BYTES + 1);
            }
            if (bytes.length > MAX_RESPONSE_BYTES) {
                throw new ApifyException(Kind.BAD_RESPONSE, "Apify: response too large");
            }
            String text = new String(bytes, StandardCharsets.UTF_8);
            int status = response.statusCode();
            if (status / 100 != 2) {
                throw failure(status, text, token);
            }
            if (text.isBlank()) {
                return mapper.createObjectNode();   // e.g. 204 from an abort
            }
            try {
                return mapper.readTree(text);
            } catch (JsonProcessingException e) {
                throw new ApifyException(Kind.BAD_RESPONSE, "Apify: returned a non-JSON response");
            }
        } catch (HttpTimeoutException e) {
            throw new ApifyException(Kind.TIMEOUT, "Apify: timed out");
        } catch (IOException e) {
            throw new ApifyException(Kind.UNREACHABLE, "Apify: could not be reached");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApifyException(Kind.UNREACHABLE, "Apify: call was interrupted");
        }
    }

    private ApifyException failure(int status, String body, String token) {
        Kind kind = switch (status) {
            case 401, 403 -> Kind.AUTH;
            case 402, 429 -> Kind.QUOTA;
            case 404 -> Kind.NOT_FOUND;
            case 400, 422 -> Kind.INVALID_REQUEST;
            default -> Kind.PROVIDER_ERROR;
        };
        String what = switch (kind) {
            case AUTH -> "the token was rejected";
            case QUOTA -> "out of credit or rate limited";
            case NOT_FOUND -> "not found (check the actor id)";
            case INVALID_REQUEST -> "rejected the request";
            default -> "provider error";
        };
        String detail = redact(extractMessage(body), token);
        return new ApifyException(kind, "Apify: " + what + " (HTTP " + status + ")" + (detail.isEmpty() ? "" : " - " + detail));
    }

    /** Only Apify's structured error message is ever surfaced - never the raw body. */
    private String extractMessage(String body) {
        try {
            JsonNode root = mapper.readTree(body);
            if (root.path("error").path("message").isTextual()) return root.path("error").path("message").asText();
            if (root.path("error").isTextual()) return root.path("error").asText();
            if (root.path("message").isTextual()) return root.path("message").asText();
        } catch (Exception ignored) {
            // not JSON: say nothing rather than echo it
        }
        return "";
    }

    private static String redact(String text, String token) {
        String result = text;
        if (token != null && !token.isEmpty()) result = result.replace(token, "[redacted]");
        result = TOKEN_LOOKALIKE.matcher(result).replaceAll("[redacted]").replaceAll("\\s+", " ").trim();
        return result.length() > MAX_DETAIL_CHARS ? result.substring(0, MAX_DETAIL_CHARS) + "..." : result;
    }
}
