package com.jobos.common.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Conservative, deterministic extraction. Never guess years, employers or qualifications.
 * Unstructured descriptions still go through the user's configured AI chain. A rule-based
 * resume fallback records its partial status and retains the original text in the Resume.
 */
public final class StructuredExtraction {
    private static final Set<String> LEVELS = Set.of("none", "bachelors", "masters", "phd");
    private static final Pattern LABEL = Pattern.compile("^\\s*([a-zA-Z][a-zA-Z ]{0,39})\\s*:\\s*(.*?)\\s*$");
    private static final Pattern YEARS = Pattern.compile("^(\\d{1,2})(?:\\s*years?)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SKILL = Pattern.compile("^[\\p{L}\\p{N}][\\p{L}\\p{N} .+#/()&_-]{0,79}$");
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("react.js", "React"), Map.entry("reactjs", "React"),
            Map.entry("node.js", "Node.js"), Map.entry("nodejs", "Node.js"),
            Map.entry("postgres", "PostgreSQL"), Map.entry("postgresql", "PostgreSQL"),
            Map.entry("js", "JavaScript"), Map.entry("ts", "TypeScript"),
            Map.entry("springboot", "Spring Boot"), Map.entry("rest apis", "REST API"));

    private StructuredExtraction() {}

    public static boolean validResume(JsonNode value) {
        return value != null && value.isObject()
                && stringArray(value.get("skills"))
                && stringArray(value.get("keywords"))
                && array(value.get("projects"))
                && array(value.get("experience"))
                && array(value.get("education"))
                && array(value.get("achievements"))
                && yearsOrUnknown(value.get("yearsExperience"))
                && levelOrUnknown(value.get("educationLevel"));
    }

    public static boolean validJob(JsonNode value) {
        return value != null && value.isObject()
                && stringArray(value.get("requiredSkills"))
                && stringArray(value.get("preferredSkills"))
                && stringArray(value.get("tools"))
                && yearsOrUnknown(value.get("yearsExperience"))
                && levelOrUnknown(value.get("educationLevel"));
    }

    private static boolean array(JsonNode value) {
        return value != null && value.isArray() && value.size() <= 500;
    }

    private static boolean stringArray(JsonNode value) {
        if (!array(value)) return false;
        for (JsonNode item : value) {
            if (!item.isTextual() || item.asText().isBlank() || item.asText().length() > 200) return false;
        }
        return true;
    }

    private static boolean yearsOrUnknown(JsonNode value) {
        return value == null || value.isNull() ||
                (value.isIntegralNumber() && value.canConvertToInt() && value.asInt() >= 0 && value.asInt() <= 80);
    }

    private static boolean levelOrUnknown(JsonNode value) {
        return value == null || value.isNull() ||
                (value.isTextual() && LEVELS.contains(value.asText().toLowerCase(Locale.ROOT)));
    }

    /** Accept an already structured JSON resume without making a redundant AI call. */
    public static Optional<JsonNode> structuredResume(ObjectMapper mapper, String text) {
        return readObject(mapper, text).filter(StructuredExtraction::validResume);
    }

    /**
     * Only accept explicit structured job input. Unknown lines are never discarded, because
     * doing so could remove required skills and inflate ATS scores.
     */
    public static Optional<JsonNode> structuredJob(ObjectMapper mapper, String text) {
        Optional<JsonNode> json = readObject(mapper, text).filter(StructuredExtraction::validJob)
                .filter(n -> n.size() <= 5 && !n.get("requiredSkills").isEmpty()
                        && n.has("yearsExperience") && n.has("educationLevel"));
        if (json.isPresent()) return json;

        Map<String, String> fields = new LinkedHashMap<>();
        if (text == null || text.length() > 50_000) return Optional.empty();
        for (String line : text.split("\\R")) {
            if (line.isBlank()) continue;
            var matcher = LABEL.matcher(line);
            if (!matcher.matches()) return Optional.empty();
            String key = matcher.group(1).strip().toLowerCase(Locale.ROOT);
            if (!Set.of("required skills", "preferred skills", "tools", "years experience", "education level").contains(key)
                    || fields.putIfAbsent(key, matcher.group(2)) != null) return Optional.empty();
        }
        // Explicit complete format only. Unspecified constraints must be marked unknown by the source.
        if (!fields.keySet().containsAll(Set.of("required skills", "preferred skills", "years experience", "education level")))
            return Optional.empty();
        Optional<List<String>> required = skills(fields.get("required skills"));
        Optional<List<String>> preferred = skills(fields.get("preferred skills"));
        Optional<List<String>> tools = skills(fields.getOrDefault("tools", "none"));
        if (required.isEmpty() || required.get().isEmpty() || preferred.isEmpty() || tools.isEmpty()) return Optional.empty();

        ObjectNode result = mapper.createObjectNode();
        result.set("requiredSkills", mapper.valueToTree(required.get()));
        result.set("preferredSkills", mapper.valueToTree(preferred.get()));
        result.set("tools", mapper.valueToTree(tools.get()));
        if (!putYears(result, fields.get("years experience")) || !putLevel(result, fields.get("education level")))
            return Optional.empty();
        return Optional.of(result);
    }

    /** Partial resume fallback: only explicitly labelled facts, no model or network required. */
    public static Optional<JsonNode> partialResume(ObjectMapper mapper, String text) {
        if (text == null || text.length() > 50_000) return Optional.empty();
        List<String> lines = text.lines().toList();
        LinkedHashSet<String> values = new LinkedHashSet<>(ResumeSkillCoverage.explicitSkills(text));
        ObjectNode result = mapper.createObjectNode();
        result.putNull("yearsExperience");
        result.putNull("educationLevel");
        for (int i = 0; i < lines.size(); i++) {
            var matcher = LABEL.matcher(lines.get(i));
            if (!matcher.matches()) continue;
            String key = matcher.group(1).strip().toLowerCase(Locale.ROOT);
            String value = matcher.group(2);
            if (key.equals("years experience") || key.equals("years of experience")) {
                putYears(result, value);
            } else if (key.equals("education level")) {
                putLevel(result, value);
            }
        }
        if (values.isEmpty()) return Optional.empty();
        result.set("skills", mapper.valueToTree(values));
        result.set("keywords", mapper.valueToTree(values));
        for (String name : List.of("projects", "experience", "education", "achievements")) result.putArray(name);
        result.put("extractionMode", "RULE_BASED_PARTIAL");
        return Optional.of(result);
    }

    private static Optional<JsonNode> readObject(ObjectMapper mapper, String text) {
        if (text == null || text.length() > 50_000 || !text.stripLeading().startsWith("{")) return Optional.empty();
        try {
            JsonNode node = mapper.reader().with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(text);
            return node != null && node.isObject() ? Optional.of(node) : Optional.empty();
        } catch (Exception ignored) { return Optional.empty(); }
    }

    private static Optional<List<String>> skills(String text) {
        if (text == null || text.isBlank()) return Optional.empty();
        if (text.equalsIgnoreCase("none")) return Optional.of(List.of());
        Map<String, String> unique = new LinkedHashMap<>();
        for (String item : text.split("[,;|]", -1)) {
            String skill = item.strip();
            // Do not convert phrases like "no Java experience" into skill claims.
            if (!SKILL.matcher(skill).matches() || skill.split("\\s+").length > 4
                    || Pattern.compile("(?i)\\b(no|not|without|learning|wanted|required|experience|familiarity)\\b").matcher(skill).find())
                return Optional.empty();
            String normalized = ALIASES.getOrDefault(skill.toLowerCase(Locale.ROOT), skill);
            unique.putIfAbsent(normalized.toLowerCase(Locale.ROOT), normalized);
        }
        if (unique.size() > 200) return Optional.empty();
        return Optional.of(new ArrayList<>(unique.values()));
    }

    private static boolean putYears(ObjectNode result, String text) {
        if (text.equalsIgnoreCase("unknown") || text.equalsIgnoreCase("none")) { result.putNull("yearsExperience"); return true; }
        var matcher = YEARS.matcher(text);
        if (!matcher.matches() || Integer.parseInt(matcher.group(1)) > 80) return false;
        result.put("yearsExperience", Integer.parseInt(matcher.group(1)));
        return true;
    }

    private static boolean putLevel(ObjectNode result, String text) {
        String value = text.toLowerCase(Locale.ROOT).strip();
        if (value.equals("unknown")) { result.putNull("educationLevel"); return true; }
        if (!LEVELS.contains(value)) return false;
        result.put("educationLevel", value);
        return true;
    }
}
