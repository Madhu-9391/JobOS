package com.jobos.discovery.normalize;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.jobs.entity.Job;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Maps one item from an Apify actor into a job. Actors name things differently, so each field is found by trying
 * the usual names (case-insensitively), unless the source's own field mapping says exactly where it is.
 *
 * The field names tried here are the conventional ones; they have NOT been checked against any particular live
 * actor. That is what the per-source mapping and the preview run are for.
 */
public final class JobItemMapper {

    public static final String MISSING_TITLE = "MISSING_TITLE";
    public static final String MISSING_COMPANY = "MISSING_COMPANY";
    public static final String MISSING_DESCRIPTION = "MISSING_DESCRIPTION";
    public static final String INVALID_URL = "INVALID_URL";
    public static final String INVALID_ITEM = "INVALID_ITEM";

    static final int MAX_DESCRIPTION_CHARS = 20_000;

    /** Either a job, or the reason the item was skipped. */
    public record Result(NormalizedJob job, String skipReason) {
        public boolean skipped() {
            return job == null;
        }
    }

    private static final List<String> TITLE = List.of("title", "jobTitle", "job_title", "positionName", "position", "role", "jobName");
    private static final List<String> COMPANY = List.of("company", "companyName", "company_name", "employer", "organization", "organisation", "hiringOrganization");
    private static final List<String> LOCATION = List.of("location", "jobLocation", "job_location", "locations", "formattedLocation", "city");
    private static final List<String> DESCRIPTION = List.of("description", "descriptionText", "descriptionPlain", "jobDescription", "job_description", "descriptionHtml", "description_html", "details");
    private static final List<String> APPLY_URL = List.of("applyUrl", "apply_url", "applyLink", "directApplyUrl", "externalApplyLink", "jobUrl", "job_url", "jobLink", "url", "link", "absolute_url");
    private static final List<String> SOURCE_ID = List.of("id", "jobId", "job_id", "jobPostingId", "postingId", "listingId", "uuid");
    private static final List<String> POSTED = List.of("postedAt", "posted_at", "postedDate", "datePosted", "date_posted", "publishedAt", "listedAt", "postedTime", "date");
    private static final List<String> SALARY = List.of("salary", "salaryText", "salaryRange", "salary_range", "compensation");
    private static final Pattern RELATIVE = Pattern.compile("(?i)(\\d+)\\s*(minute|hour|day|week|month)s?\\s+ago");
    private static final Pattern PATH_PART = Pattern.compile("([^.\\[\\]]+)((?:\\[\\d+\\])*)");

    private JobItemMapper() {
    }

    public static Result map(JsonNode item, JsonNode fieldMapping) {
        return map(item, fieldMapping, Instant.now());
    }

    static Result map(JsonNode item, JsonNode fieldMapping, Instant now) {
        if (item == null || !item.isObject()) {
            return skip(INVALID_ITEM);
        }
        String title = clip(HtmlText.toPlain(text(item, fieldMapping, "title", TITLE), 600), 500);
        if (title.isEmpty()) return skip(MISSING_TITLE);
        String company = clip(HtmlText.toPlain(text(item, fieldMapping, "company", COMPANY), 400), 255);
        if (company.isEmpty()) return skip(MISSING_COMPANY);
        String description = HtmlText.toPlain(text(item, fieldMapping, "description", DESCRIPTION), MAX_DESCRIPTION_CHARS);
        if (description.isEmpty()) return skip(MISSING_DESCRIPTION);
        Optional<String> url = UrlCanonicalizer.canonical(text(item, fieldMapping, "applyUrl", APPLY_URL));
        if (url.isEmpty()) return skip(INVALID_URL);

        String location = clip(HtmlText.toPlain(text(item, fieldMapping, "location", LOCATION), 400), 255);
        String salary = clip(HtmlText.toPlain(text(item, fieldMapping, "salary", SALARY), 200), 100);
        return new Result(new NormalizedJob(
                sourceJobId(item, fieldMapping, url.get()), title, company, location.isEmpty() ? null : location, description, url.get(),
                parseDate(first(item, fieldMapping, "postedAt", POSTED), now), remoteType(item, title, location), salary.isEmpty() ? null : salary), null);
    }

    // ---------------------------------------------------------------- finding values

    private static String text(JsonNode item, JsonNode mapping, String target, List<String> candidates) {
        return FieldMappingDetector.textValue(first(item, mapping, target, candidates), target);
    }

    /** The mapped path if the source gave one, otherwise the first candidate name present and non-empty. */
    private static JsonNode first(JsonNode item, JsonNode mapping, String target, List<String> candidates) {
        if (mapping != null && mapping.hasNonNull(target)) {
            return at(item, mapping.get(target).asText());
        }
        Map<String, String> byLowerCase = new HashMap<>();
        Iterator<String> names = item.fieldNames();
        while (names.hasNext()) {
            String name = names.next();
            byLowerCase.putIfAbsent(name.toLowerCase(Locale.ROOT), name);
        }
        for (String candidate : candidates) {
            String actual = byLowerCase.get(candidate.toLowerCase(Locale.ROOT));
            if (actual != null && !FieldMappingDetector.textValue(item.get(actual), target).isBlank()) {
                return item.get(actual);
            }
        }
        FieldMappingDetector.Suggestion suggestion = FieldMappingDetector.suggest(List.of(item)).get(target);
        if (suggestion != null) {
            JsonNode detected = at(item, suggestion.path());
            if (!FieldMappingDetector.textValue(detected, target).isBlank()) {
                return detected;
            }
        }
        return null;
    }

    /** "company.name", "locations[0]" and "a.b[1].c" are all understood. */
    static JsonNode at(JsonNode root, String path) {
        JsonNode node = root;
        for (String part : path.split("\\.")) {
            Matcher m = PATH_PART.matcher(part);
            if (node == null || !m.matches()) return null;
            node = node.get(m.group(1));
            Matcher index = Pattern.compile("\\[(\\d+)\\]").matcher(m.group(2));
            while (node != null && index.find()) {
                node = node.get(Integer.parseInt(index.group(1)));
            }
        }
        return node;
    }

    public static String skipMessage(String reason) {
        return switch (reason) {
            case MISSING_TITLE -> "No job title was found in the actor item.";
            case MISSING_COMPANY -> "No company name was found in the actor item.";
            case MISSING_DESCRIPTION -> "No job description was found in the actor item.";
            case INVALID_URL -> "No safe HTTP(S) job or application URL was found.";
            case INVALID_ITEM -> "The actor item was not a JSON object.";
            case "EXPIRED" -> "The posting is older than the 45-day import window.";
            default -> "The item could not be mapped to a job.";
        };
    }

    private static String sourceJobId(JsonNode item, JsonNode mapping, String canonicalUrl) {
        String id = FieldMappingDetector.textValue(first(item, mapping, "sourceJobId", SOURCE_ID), "sourceJobId").trim();
        if (!id.isEmpty() && id.length() <= 200 && id.matches("[\\p{L}\\p{N}._:~-]+")) return id;
        // No usable id: derive a stable one from the canonical URL, so the same posting is recognised next time.
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(canonicalUrl.getBytes(StandardCharsets.UTF_8));
            return "u-" + HexFormat.of().formatHex(hash).substring(0, 24);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    // ---------------------------------------------------------------- dates and remote work

    static Instant parseDate(JsonNode node, Instant now) {
        if (node == null || node.isNull()) return null;
        if (node.isNumber()) {
            long n = node.asLong();
            if (n <= 0) return null;
            return Instant.ofEpochMilli(n > 100_000_000_000L ? n : n * 1000);
        }
        String s = node.asText("").trim();
        if (s.isEmpty()) return null;
        try { return Instant.parse(s); } catch (Exception ignored) { /* try the next format */ }
        try { return OffsetDateTime.parse(s).toInstant(); } catch (Exception ignored) { /* next */ }
        try { return LocalDateTime.parse(s).toInstant(ZoneOffset.UTC); } catch (Exception ignored) { /* next */ }
        try { return LocalDate.parse(s).atStartOfDay().toInstant(ZoneOffset.UTC); } catch (Exception ignored) { /* next */ }
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.equals("today") || lower.equals("just now") || lower.contains("moments ago")) return now;
        if (lower.equals("yesterday")) return now.minus(1, ChronoUnit.DAYS);
        Matcher m = RELATIVE.matcher(s);
        if (m.find()) {
            long amount = Long.parseLong(m.group(1));
            return switch (m.group(2).toLowerCase(Locale.ROOT)) {
                case "minute" -> now.minus(amount, ChronoUnit.MINUTES);
                case "hour" -> now.minus(amount, ChronoUnit.HOURS);
                case "day" -> now.minus(amount, ChronoUnit.DAYS);
                case "week" -> now.minus(amount * 7, ChronoUnit.DAYS);
                default -> now.minus(amount * 30, ChronoUnit.DAYS);
            };
        }
        return null;
    }

    /** Only the location, the title or an explicit flag count: "remote" somewhere in a long description does not. */
    private static Job.RemoteType remoteType(JsonNode item, String title, String location) {
        for (String flag : List.of("isRemote", "remote", "is_remote")) {
            if (item.has(flag) && item.get(flag).asBoolean(false)) return Job.RemoteType.REMOTE;
        }
        String haystack = (title + " " + location).toLowerCase(Locale.ROOT);
        if (haystack.contains("remote") || haystack.contains("work from home") || haystack.contains("wfh")) return Job.RemoteType.REMOTE;
        if (haystack.contains("hybrid")) return Job.RemoteType.HYBRID;
        return null;   // unknown is honest; guessing ONSITE would mislabel genuinely remote roles
    }

    private static String clip(String s, int max) {
        String oneLine = s.replaceAll("\\s+", " ").trim();
        return oneLine.length() > max ? oneLine.substring(0, max).trim() : oneLine;
    }

    private static Result skip(String reason) {
        return new Result(null, reason);
    }
}
