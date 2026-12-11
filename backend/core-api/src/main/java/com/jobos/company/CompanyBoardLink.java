package com.jobos.company;

import com.jobos.discovery.normalize.UrlCanonicalizer;
import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

record CompanyBoardLink(String provider, String key) {
    private static final Pattern BOARD = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9_-]{0,95}");

    static String canonicalHttps(String input) {
        return UrlCanonicalizer.canonical(input).filter(url -> url.startsWith("https://"))
                .orElseThrow(() -> new IllegalArgumentException("Enter a public HTTPS careers URL."));
    }

    static Optional<CompanyBoardLink> detect(String url) {
        URI uri = URI.create(url);
        String path = uri.getPath().substring(1);
        if (uri.getPort() != -1 && uri.getPort() != 443 || !BOARD.matcher(path).matches()) return Optional.empty();
        return switch (uri.getHost().toLowerCase(Locale.ROOT)) {
            case "boards.greenhouse.io", "job-boards.greenhouse.io" -> Optional.of(new CompanyBoardLink("greenhouse", path));
            case "jobs.lever.co" -> Optional.of(new CompanyBoardLink("lever", path));
            case "jobs.eu.lever.co" -> Optional.of(new CompanyBoardLink("lever", "eu:" + path));
            case "jobs.ashbyhq.com" -> Optional.of(new CompanyBoardLink("ashby", path));
            default -> Optional.empty();
        };
    }
}
