package com.jobos.jobs.service;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Recognizes job URLs without opening a LinkedIn page or resolving redirect links. */
public record LinkedInJobLink(String postingId) {
    private static final Pattern POSTING = Pattern.compile("^/jobs/view/(?:[^/]+-)?([0-9]{1,20})/?$");

    public String url() {
        return "https://www.linkedin.com/jobs/view/" + postingId + "/";
    }

    public static Optional<LinkedInJobLink> parse(String url) {
        URI uri = uri(url);
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme()) || uri.getUserInfo() != null
                || uri.getPort() != -1 && uri.getPort() != 443 || !isLinkedInHost(uri.getHost())) {
            return Optional.empty();
        }
        var match = POSTING.matcher(uri.getPath());
        return match.matches() ? Optional.of(new LinkedInJobLink(match.group(1))) : Optional.empty();
    }

    public static boolean requiresManualHandoff(String url) {
        URI uri = uri(url);
        if (uri == null || uri.getHost() == null) return false;
        String host = normalizeHost(uri.getHost());
        return isLinkedInHost(host) || host.equals("lnkd.in") || host.endsWith(".lnkd.in");
    }

    private static URI uri(String url) {
        if (url == null) return null;
        try {
            return URI.create(url.strip());
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    private static boolean isLinkedInHost(String host) {
        if (host == null) return false;
        return normalizeHost(host).equals("linkedin.com") || normalizeHost(host).endsWith(".linkedin.com");
    }

    private static String normalizeHost(String host) {
        return host.toLowerCase(Locale.ROOT).replaceFirst("\\.$", "");
    }
}
