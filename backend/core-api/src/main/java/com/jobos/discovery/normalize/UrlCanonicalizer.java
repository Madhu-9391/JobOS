package com.jobos.discovery.normalize;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Turns a scraped URL into one stable, safe-to-store form, or refuses it.
 *
 * Refusals matter beyond tidiness: the application Copilot later opens apply URLs in a headless browser
 * running inside the same network as the database and the message queue. A scraped URL that pointed at
 * "http://postgres:5432" or a cloud metadata address would otherwise turn a job posting into a way of
 * reaching those, so only ordinary public host NAMES are accepted - no IP addresses, no single-label names
 * such as Docker service names, no local or internal suffixes, no embedded credentials.
 */
public final class UrlCanonicalizer {

    public static final int MAX_LENGTH = 1000;

    private static final Pattern TRACKING_PARAM = Pattern.compile(
            "(?i)(utm_.*|gclid|fbclid|msclkid|mc_.*|trk|trk[A-Z].*|trackingid|refid|ref|referrer|source|src|lipi|midtoken|midsig|otptoken|ebp|originalsubdomain|_ga|_gl)");
    private static final Pattern HOST_NAME = Pattern.compile("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+");
    private static final Pattern ALL_DIGITS_AND_DOTS = Pattern.compile("[0-9.]+");
    private static final Pattern LAST_LABEL_HAS_LETTER = Pattern.compile(".*\\.[a-z0-9-]*[a-z][a-z0-9-]*");
    private static final Set<String> INTERNAL_SUFFIXES = Set.of(".local", ".localhost", ".internal", ".lan", ".home", ".corp", ".intranet", ".test", ".invalid");

    private UrlCanonicalizer() {
    }

    public static Optional<String> canonical(String raw) {
        if (raw == null) return Optional.empty();
        String s = raw.trim();
        if (s.isEmpty() || s.length() > 2000 || s.chars().anyMatch(c -> c <= 32 || c == 127)) return Optional.empty();

        URI uri;
        try {
            uri = new URI(s);
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) return Optional.empty();
        if (uri.getRawUserInfo() != null) return Optional.empty();   // credentials embedded in a URL
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!isPublicHostName(host)) return Optional.empty();

        StringBuilder out = new StringBuilder(scheme).append("://").append(host);
        int port = uri.getPort();
        if (port != -1 && !(scheme.equals("http") && port == 80) && !(scheme.equals("https") && port == 443)) out.append(':').append(port);
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        if (path.length() > 1 && path.endsWith("/")) path = path.substring(0, path.length() - 1);
        out.append(path);

        if (uri.getRawQuery() != null) {
            StringBuilder kept = new StringBuilder();
            for (String pair : uri.getRawQuery().split("&")) {
                String name = pair.contains("=") ? pair.substring(0, pair.indexOf('=')) : pair;
                if (pair.isEmpty() || TRACKING_PARAM.matcher(name).matches()) continue;
                if (kept.length() > 0) kept.append('&');
                kept.append(pair);
            }
            if (kept.length() > 0) out.append('?').append(kept);
        }
        return out.length() > MAX_LENGTH ? Optional.empty() : Optional.of(out.toString());
    }

    private static boolean isPublicHostName(String host) {
        if (host.isEmpty() || host.length() > 253 || host.startsWith("[")) return false;   // empty, or an IPv6 literal
        if (ALL_DIGITS_AND_DOTS.matcher(host).matches()) return false;                     // an IPv4 literal
        if (!HOST_NAME.matcher(host).matches()) return false;                              // single-label names fail here: they need a dot
        if (!LAST_LABEL_HAS_LETTER.matcher(host).matches()) return false;                  // a real TLD has a letter; "0x7f.0.0.1" does not
        return INTERNAL_SUFFIXES.stream().noneMatch(host::endsWith);
    }
}
