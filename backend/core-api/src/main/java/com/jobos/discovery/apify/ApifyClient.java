package com.jobos.discovery.apify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.discovery.apify.ApifyException.Kind;
import com.jobos.discovery.properties.ApifyProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.net.URLEncoder;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/**
 * The few Apify API calls discovery needs. Every method takes the token as an argument: this class holds
 * no credential of its own, so a call can only ever be made with the token of whoever it is made for.
 *
 * The endpoints and parameters are written from Apify's public API documentation and have NOT been
 * exercised against the live service from the build environment - they are tested against a local
 * stand-in server. Verify them against your own account before relying on them.
 */
@Component
@RequiredArgsConstructor
public class ApifyClient {

    // "username~actor-name" (or "username/actor-name", normalised) or a bare actor id. Each part must START with a
    // letter or digit: otherwise ".." would pass and turn /v2/acts/{id}/runs into a different endpoint.
    private static final Pattern ACTOR_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*(~[A-Za-z0-9][A-Za-z0-9._-]*)?");
    private static final Pattern OPAQUE_ID = Pattern.compile("[A-Za-z0-9]{6,64}");

    private final ApifyHttp http;
    private final ApifyProperties properties;
    private final ObjectMapper mapper;

    /** Accepts "user/actor" as shown in the Apify Store and returns the "user~actor" form the API wants. */
    public static String normalizeActorId(String actorId) {
        String normalized = actorId == null ? "" : actorId.trim().replace('/', '~');
        if (normalized.length() > 200 || !ACTOR_ID.matcher(normalized).matches()) {
            throw new IllegalArgumentException("Not a valid Apify actor id");
        }
        return normalized;
    }

    /** Confirms the token works and returns the Apify username it belongs to. */
    public String whoAmI(String token) {
        String username = http.send("GET", "/v2/users/me", token, null).path("data").path("username").asText(null);
        if (username == null || username.isBlank()) {
            throw new ApifyException(Kind.BAD_RESPONSE, "Apify: the response did not say whose token this is");
        }
        return username;
    }

    public record FallbackBuild(String actorId, String buildId, String status) {}

    public FallbackBuild ensureFallback(String token) {
        String name = "jobos-greenhouse-discovery-v1";
        String description = "JobOS private discovery actor for public Greenhouse boards.";
        String actor = normalizeActorId(whoAmI(token) + "~" + name);
        JsonNode details;
        try {
            details = http.send("GET", "/v2/acts/" + actor, token, null).path("data");
        } catch (ApifyException failure) {
            if (failure.getKind() != Kind.NOT_FOUND) throw failure;
            var spec = mapper.createObjectNode().put("name", name).put("title", "JobOS Greenhouse discovery")
                    .put("isPublic", false).put("description", description);
            var files = spec.putArray("versions").addObject().put("versionNumber", "0.1")
                    .put("buildTag", "latest").put("sourceType", "SOURCE_FILES").putArray("sourceFiles");
            for (String file : List.of("Dockerfile", "main.mjs", "package.json", "INPUT_SCHEMA.json", "actor.json")) {
                try (var stream = ApifyClient.class.getResourceAsStream("/apify/jobos-greenhouse/" + file)) {
                    if (stream == null) throw new IllegalStateException("Missing fallback actor file " + file);
                    String path = file.equals("actor.json") || file.equals("INPUT_SCHEMA.json") ? ".actor/" + file : file;
                    files.addObject().put("name", path).put("format", "TEXT").put("content", new String(stream.readAllBytes(), StandardCharsets.UTF_8));
                } catch (java.io.IOException unreadable) {
                    throw new IllegalStateException("Could not read fallback actor source", unreadable);
                }
            }
            details = http.send("POST", "/v2/acts", token, spec).path("data");
        }
        if (details.path("isPublic").asBoolean(true) || !description.equals(details.path("description").asText())) {
            throw new ApifyException(Kind.INVALID_REQUEST, "The fallback actor name belongs to a different actor.");
        }
        String id = requireOpaqueId(details.path("id").asText());
        String builds = "/v2/acts/" + id + "/builds";
        JsonNode list = http.send("GET", builds + "?desc=true&limit=1", token, null).path("data").path("items");
        if (!list.isArray()) throw new ApifyException(Kind.BAD_RESPONSE, "Missing actor build list");
        JsonNode build = list.isEmpty() ? null : list.get(0);
        if (build == null || List.of("FAILED", "ABORTED", "TIMED-OUT").contains(build.path("status").asText())) {
            build = http.send("POST", builds + "?version=0.1", token, null).path("data");
        }
        return new FallbackBuild(id, requireOpaqueId(build.path("id").asText()), build.path("status").asText());
    }

    public String buildStatus(String token, String id) {
        return http.send("GET", "/v2/actor-builds/" + requireOpaqueId(id), token, null).path("data").path("status").asText();
    }

    /**
     * Searches the authenticated user's visible Apify Store catalog. Apify's search endpoint
     * returns one relevance-ranked page (up to 100 items); do not attempt offset pagination on
     * search results because the current Store API ignores offset for search queries.
     */
    public List<ApifyActorStoreResult> searchStore(String token, String query, int requestedLimit) {
        String normalizedQuery = query == null ? "" : query.trim();
        if (normalizedQuery.length() < 2 || normalizedQuery.length() > 100) {
            throw new IllegalArgumentException("Search query must contain 2 to 100 characters");
        }
        int limit = Math.max(1, Math.min(requestedLimit, 20));
        String encodedQuery = URLEncoder.encode(normalizedQuery, StandardCharsets.UTF_8);
        JsonNode response = http.send("GET", "/v2/store?search=" + encodedQuery + "&limit=" + limit, token, null);
        JsonNode items = response.path("data").path("items");
        if (!items.isArray()) {
            throw new ApifyException(Kind.BAD_RESPONSE, "Apify Store: the search response did not contain an item list");
        }
        List<ApifyActorStoreResult> results = new ArrayList<>();
        for (JsonNode item : items) {
            String username = item.path("username").asText("").trim();
            String name = item.path("name").asText("").trim();
            if (username.isBlank() || name.isBlank()) continue;
            String actorId;
            try {
                actorId = normalizeActorId(username + "/" + name);
            } catch (IllegalArgumentException malformedStoreItem) {
                continue;
            }
            JsonNode stats = item.path("stats");
            JsonNode pricing = item.path("currentPricingInfo");
            results.add(new ApifyActorStoreResult(
                    actorId,
                    firstNonBlank(item.path("title").asText(null), name),
                    item.path("description").asText(""),
                    item.path("readmeSummary").asText(""),
                    item.path("notice").asText(null),
                    item.path("isVerified").asBoolean(false),
                    stats.path("actorReviewRating").isNumber() ? stats.path("actorReviewRating").asDouble() : null,
                    stats.path("actorReviewCount").isIntegralNumber() ? stats.path("actorReviewCount").asInt() : null,
                    stats.path("totalUsers").isIntegralNumber() ? stats.path("totalUsers").asLong() : null,
                    pricing.path("pricingModel").asText("UNKNOWN"),
                    safeStoreUrl(item.path("url").asText("")),
                    item.path("pictureUrl").asText(null)
            ));
        }
        return List.copyOf(results);
    }

    /**
     * Reads public-safe Actor metadata and its current input schema. The Actor details endpoint
     * exposes the latest build id and exampleRunInput; the build endpoint exposes the canonical
     * actorDefinition.input JSON Schema (inputSchema is retained as a deprecated fallback).
     */
    public ApifyActorInspection inspectActor(String token, String actorId) {
        String normalizedId = normalizeActorId(actorId);
        JsonNode actor = http.send("GET", "/v2/acts/" + normalizedId, token, null).path("data");
        if (actor.isMissingNode() || actor.isNull() || actor.path("id").asText("").isBlank()) {
            throw new ApifyException(Kind.BAD_RESPONSE, "Apify: actor details were missing from the response");
        }

        JsonNode exampleInput = mapper.createObjectNode();
        String exampleBody = actor.path("exampleRunInput").path("body").asText(null);
        if (exampleBody != null && !exampleBody.isBlank()) {
            try {
                exampleInput = mapper.readTree(exampleBody);
            } catch (Exception ignored) {
                // Invalid or non-JSON examples must not prevent inspection; an empty object is safe.
                exampleInput = mapper.createObjectNode();
            }
        }

        JsonNode schema = null;
        String buildNumber = null;
        String buildId = actor.path("taggedBuilds").path("latest").path("buildId").asText(null);
        if (buildId != null && OPAQUE_ID.matcher(buildId).matches()) {
            try {
                JsonNode build = http.send("GET", "/v2/actor-builds/" + buildId, token, null).path("data");
                buildNumber = build.path("buildNumber").asText(null);
                schema = build.path("actorDefinition").path("input");
                if (schema.isMissingNode() || schema.isNull() || !schema.isObject()) {
                    String legacySchema = build.path("inputSchema").asText(null);
                    if (legacySchema != null && !legacySchema.isBlank()) {
                        try {
                            schema = mapper.readTree(legacySchema);
                        } catch (Exception ignored) {
                            schema = null;
                        }
                    }
                }
            } catch (ApifyException e) {
                // The Actor itself was found. A deleted/unavailable latest build should only
                // disable schema-driven configuration, not misreport the Actor as missing.
                if (e.getKind() != Kind.NOT_FOUND) throw e;
                schema = null;
            }
        }

        if (schema == null || schema.isMissingNode() || schema.isNull() || !schema.isObject()) {
            schema = null;
        }

        return new ApifyActorInspection(
                normalizedId,
                firstNonBlank(actor.path("title").asText(null), actor.path("name").asText(null)),
                actor.path("description").asText(null),
                actor.path("isDeprecated").asBoolean(false),
                buildNumber,
                schema,
                exampleInput,
                schema != null
        );
    }

    private static String safeStoreUrl(String value) {
        if (value == null || value.isBlank()) return "";
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            if ("https".equalsIgnoreCase(uri.getScheme())
                    && host != null
                    && (host.equalsIgnoreCase("apify.com") || host.equalsIgnoreCase("www.apify.com"))
                    && uri.getUserInfo() == null) {
                return uri.toString();
            }
        } catch (IllegalArgumentException ignored) {
            // A malformed public Store URL is omitted rather than rendered as a clickable link.
        }
        return "";
    }

    private static String firstNonBlank(String first, String second) {
        return first == null || first.isBlank() ? second : first;
    }

    public record ApifyActorInspection(String actorId, String title, String description,
                                       boolean deprecated, String buildNumber, JsonNode inputSchema,
                                       JsonNode exampleInput, boolean schemaAvailable) { }

    public record ApifyActorStoreResult(String actorId, String title, String description, String readmeSummary,
                                        String notice, boolean verified, Double rating, Integer reviewCount,
                                        Long totalUsers, String pricingModel, String storeUrl, String pictureUrl) { }

    /** Starts an actor run. maxItems asks Apify to stop paying for results beyond that many. */
    public ApifyRun startRun(String token, String actorId, JsonNode input, int maxItems) {
        String path = "/v2/acts/" + normalizeActorId(actorId) + "/runs?maxItems=" + maxItems
                + "&timeout=" + properties.getRunTimeoutSeconds();
        return toRun(http.send("POST", path, token, input == null ? mapper.createObjectNode() : input));
    }

    public ApifyRun getRun(String token, String runId) {
        return toRun(http.send("GET", "/v2/actor-runs/" + requireOpaqueId(runId), token, null));
    }

    public void abortRun(String token, String runId) {
        http.send("POST", "/v2/actor-runs/" + requireOpaqueId(runId) + "/abort", token, null);
    }

    /** One page of a run's results, as the raw items the actor produced. */
    public List<JsonNode> fetchItems(String token, String datasetId, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > properties.getPageSize()) {
            throw new IllegalArgumentException("offset/limit out of range");
        }
        JsonNode response = http.send("GET", "/v2/datasets/" + requireOpaqueId(datasetId)
                + "/items?format=json&clean=true&offset=" + offset + "&limit=" + limit, token, null);
        if (!response.isArray()) {
            throw new ApifyException(Kind.BAD_RESPONSE, "Apify: the dataset did not come back as a list");
        }
        List<JsonNode> items = new ArrayList<>();
        response.forEach(items::add);
        return items;
    }

    private ApifyRun toRun(JsonNode response) {
        JsonNode data = response.path("data");
        String id = data.path("id").asText(null);
        if (id == null || id.isBlank()) {
            throw new ApifyException(Kind.BAD_RESPONSE, "Apify: the response did not describe a run");
        }
        return new ApifyRun(id, data.path("status").asText(""), data.path("defaultDatasetId").asText(null),
                data.hasNonNull("usageTotalUsd") ? data.path("usageTotalUsd").asDouble() : null,
                data.path("statusMessage").asText(null));
    }

    private static String requireOpaqueId(String id) {
        if (id == null || !OPAQUE_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("Not a valid Apify id");
        }
        return id;
    }
}
