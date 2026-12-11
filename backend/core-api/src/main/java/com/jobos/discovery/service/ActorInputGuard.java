package com.jobos.discovery.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.common.exception.AuthException;

import java.util.Iterator;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Validates the JSON a user hands to an Apify actor. Two jobs: keep it bounded, and keep logins out of it.
 *
 * JobOS only collects public listings and never signs in to a portal on a user's behalf. But the actor input is
 * free-form JSON that is stored and shown back, and some actors accept a session cookie or password there. Storing
 * one in plain text would be a serious mistake that is easy to make, so input containing a credential-looking key
 * is refused outright.
 */
final class ActorInputGuard {

    static final int MAX_CHARS = 20_000;
    private static final int MAX_DEPTH = 6;
    private static final int MAX_NODES = 2_000;
    private static final Pattern CREDENTIAL_KEY =
            Pattern.compile("(?i).*(cookie|password|passwd|secret|token|apikey|api_key|authorization|session|li_at|credential).*");

    private ActorInputGuard() {
    }

    static JsonNode requireSafe(JsonNode input) {
        if (input == null || input.isNull()) {
            return new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        }
        if (!input.isObject()) {
            throw new AuthException("INVALID_SOURCE_INPUT", "The actor input must be a JSON object.");
        }
        if (input.toString().length() > MAX_CHARS) {
            throw new AuthException("INVALID_SOURCE_INPUT", "The actor input is too large (limit " + MAX_CHARS + " characters).");
        }
        int[] nodes = {0};
        walk(input, 1, nodes);
        return input;
    }

    private static void walk(JsonNode node, int depth, int[] nodes) {
        if (depth > MAX_DEPTH || ++nodes[0] > MAX_NODES) {
            throw new AuthException("INVALID_SOURCE_INPUT", "The actor input is nested too deeply or has too many entries.");
        }
        if (node.isObject()) {
            for (Iterator<Map.Entry<String, JsonNode>> it = node.fields(); it.hasNext(); ) {
                Map.Entry<String, JsonNode> entry = it.next();
                if (CREDENTIAL_KEY.matcher(entry.getKey()).matches()) {
                    throw new AuthException("INPUT_CONTAINS_CREDENTIALS", "The actor input may not contain logins, cookies or tokens "
                            + "(found '" + entry.getKey() + "'). JobOS only collects public listings and never signs in on your behalf.");
                }
                walk(entry.getValue(), depth + 1, nodes);
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                walk(child, depth + 1, nodes);
            }
        }
    }
}
