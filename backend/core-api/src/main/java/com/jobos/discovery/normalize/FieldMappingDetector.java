package com.jobos.discovery.normalize;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Infers likely JobOS field paths from a sample of arbitrary actor records. */
public final class FieldMappingDetector {

    public record Suggestion(String path, int confidence) {
    }

    private static final Map<String, List<String>> ALIASES = Map.of(
            "title", List.of("title", "jobtitle", "position", "positionname", "role", "jobname", "designation"),
            "company", List.of("company", "companyname", "employer", "employername", "organization",
                    "organisation", "hiringorganization"),
            "location", List.of("location", "joblocation", "locations", "city", "workplace"),
            "description", List.of("description", "jobdescription", "descriptionfull", "details",
                    "responsibilities", "jobsummary", "summary"),
            "applyUrl", List.of("applyurl", "applicationurl", "applylink", "externalapplyurl",
                    "externalapplylink", "joburl", "joblink", "url", "link", "absoluteurl"),
            "sourceJobId", List.of("id", "jobid", "jobpostingid", "postingid", "listingid", "uuid"),
            "postedAt", List.of("postedat", "posteddate", "dateposted", "createddate", "publishedat", "listedat"),
            "salary", List.of("salary", "salarytext", "salaryrange", "compensation")
    );
    private static final int MAX_DEPTH = 6;
    private static final int MAX_CANDIDATES = 500;

    private FieldMappingDetector() {
    }

    public static Map<String, Suggestion> suggest(List<JsonNode> samples) {
        Map<String, JsonNode> paths = new LinkedHashMap<>();
        for (JsonNode sample : samples) {
            collect(sample, "", 0, paths);
            if (paths.size() >= MAX_CANDIDATES) {
                break;
            }
        }

        Map<String, Suggestion> suggestions = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> target : ALIASES.entrySet()) {
            paths.entrySet().stream()
                    .map(candidate -> new ScoredPath(candidate.getKey(), candidate.getValue(),
                            score(candidate.getKey(), candidate.getValue(), target.getKey(), target.getValue())))
                    .filter(candidate -> candidate.score() > 0)
                    .max(Comparator.comparingInt(ScoredPath::score))
                    .ifPresent(candidate -> suggestions.put(target.getKey(),
                            new Suggestion(candidate.path(), confidence(candidate.score()))));
        }
        return suggestions;
    }

    private static void collect(JsonNode node, String prefix, int depth, Map<String, JsonNode> paths) {
        if (node == null || node.isNull() || depth > MAX_DEPTH || paths.size() >= MAX_CANDIDATES) {
            return;
        }
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext() && paths.size() < MAX_CANDIDATES) {
                Map.Entry<String, JsonNode> field = fields.next();
                String path = prefix.isEmpty() ? field.getKey() : prefix + "." + field.getKey();
                paths.putIfAbsent(path, field.getValue());
                collect(field.getValue(), path, depth + 1, paths);
            }
        } else if (node.isArray()) {
            for (int i = 0; i < Math.min(node.size(), 2) && paths.size() < MAX_CANDIDATES; i++) {
                String path = prefix + "[" + i + "]";
                paths.putIfAbsent(path, node.get(i));
                collect(node.get(i), path, depth + 1, paths);
            }
        }
    }

    private static int score(String path, JsonNode value, String target, List<String> aliases) {
        String normalized = normalize(path);
        int semantic = 0;
        for (String alias : aliases) {
            if (normalized.equals(alias)) {
                semantic = Math.max(semantic, 100);
            } else if (normalized.endsWith(alias)) {
                semantic = Math.max(semantic, 72);
            } else if (normalized.contains(alias)) {
                semantic = Math.max(semantic, 55);
            }
        }
        if (semantic == 0) {
            return 0;
        }

        int quality = textValue(value, target).isBlank() ? -45 : value.isTextual() ? 20 : 8;
        int depthPenalty = (int) path.chars().filter(character -> character == '.').count() * 2;
        depthPenalty += (int) path.chars().filter(character -> character == '[').count() * 3;
        return semantic + quality - depthPenalty;
    }

    static String textValue(JsonNode node, String target) {
        if (node == null || node.isNull()) {
            return "";
        }
        if (node.isValueNode()) {
            return node.asText("").trim();
        }
        if (node.isObject()) {
            for (String key : preferredValueKeys(target)) {
                JsonNode value = node.get(key);
                if (value != null && !value.isNull()) {
                    String text = textValue(value, target);
                    if (!text.isBlank()) {
                        return text;
                    }
                }
            }
            return "";
        }
        if (node.isArray()) {
            List<String> values = new ArrayList<>();
            for (JsonNode child : node) {
                String value = textValue(child, target);
                if (!value.isBlank() && values.size() < 3) {
                    values.add(value);
                }
            }
            return String.join(", ", values);
        }
        return "";
    }

    private static List<String> preferredValueKeys(String target) {
        return switch (target) {
            case "title" -> List.of("title", "name", "label", "text", "value");
            case "company" -> List.of("name", "companyName", "organizationName", "displayName", "label", "title", "text", "value");
            case "description" -> List.of("full", "description", "text", "html", "plain", "content", "short", "value");
            case "applyUrl" -> List.of("applyUrl", "applicationUrl", "url", "link", "href", "value");
            case "location" -> List.of("label", "name", "city", "text", "value");
            case "salary" -> List.of("label", "range", "text", "value");
            case "postedAt" -> List.of("postedAt", "date", "timestamp", "value");
            default -> List.of("id", "jobId", "value", "name", "text");
        };
    }

    private static String normalize(String path) {
        return path.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static int confidence(int score) {
        return Math.max(50, Math.min(99, 60 + score - 100));
    }

    private record ScoredPath(String path, JsonNode value, int score) {
    }
}
