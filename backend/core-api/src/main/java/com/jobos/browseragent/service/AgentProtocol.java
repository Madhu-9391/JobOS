package com.jobos.browseragent.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** The desktop relay is a fixed browser RPC protocol, not a generic network or shell tunnel. */
public final class AgentProtocol {
    private AgentProtocol() { }
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String UUID = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final Pattern SESSION = Pattern.compile("/automate/session/(" + UUID + ")");
    // Desktop interaction uses the visible local window. Do not relay password/MFA keystrokes.
    private static final Pattern ACTION = Pattern.compile("/automate/session/(" + UUID + ")/(continue|refill|profile-resume-upload|submit|discard)");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");

    public static String issueToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    public static boolean validToken(String token) { return token != null && TOKEN.matcher(token).matches(); }
    public static String digest(String token) {
        if (!validToken(token)) throw new IllegalArgumentException("Invalid device credential format");
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    public static boolean isCreate(String method, String path) {
        return "POST".equals(method) && ("/automate/session".equals(path) || "/automate/profile-sync/session".equals(path));
    }
    public static boolean isAllowed(String method, String path) {
        if (path == null) return false;
        return isCreate(method, path) || ("GET".equals(method) && SESSION.matcher(path).matches())
                || ("POST".equals(method) && ACTION.matcher(path).matches());
    }
    public static boolean isSessionId(String id) { return id != null && id.matches(UUID); }
    public static String sessionId(String path) {
        if (path == null) return null;
        var session = SESSION.matcher(path);
        if (session.matches()) return session.group(1);
        var action = ACTION.matcher(path);
        return action.matches() ? action.group(1) : null;
    }
}
