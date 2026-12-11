package com.jobos.discovery.normalize;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.common.exception.AuthException;

import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Tells the importer which field of an actor's output holds what: {"title": "jobTitle", "company": "company.name"}.
 * Actors name things differently, so the importer auto-detects common names and a user can override them here.
 */
public final class FieldMapping {

    public static final Set<String> TARGETS = Set.of("title", "company", "location", "description", "applyUrl", "sourceJobId", "postedAt", "salary");
    private static final Pattern PATH = Pattern.compile("[A-Za-z0-9_.\\[\\]-]{1,100}");

    private FieldMapping() {
    }

    /** Null or an empty object means "auto-detect everything". Otherwise only known targets and plain paths are allowed. */
    public static JsonNode validated(JsonNode mapping) {
        if (mapping == null || mapping.isNull() || (mapping.isObject() && mapping.isEmpty())) {
            return null;
        }
        if (!mapping.isObject()) {
            throw new AuthException("INVALID_FIELD_MAPPING", "The field mapping must be an object like {\"title\": \"jobTitle\"}.");
        }
        for (Iterator<Map.Entry<String, JsonNode>> it = mapping.fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> entry = it.next();
            if (!TARGETS.contains(entry.getKey())) {
                throw new AuthException("INVALID_FIELD_MAPPING", "Unknown field '" + entry.getKey() + "'. Allowed: " + TARGETS + ".");
            }
            if (!entry.getValue().isTextual() || !PATH.matcher(entry.getValue().asText()).matches()) {
                throw new AuthException("INVALID_FIELD_MAPPING", "'" + entry.getKey() + "' must map to a plain field name such as company.name.");
            }
        }
        return mapping;
    }
}
