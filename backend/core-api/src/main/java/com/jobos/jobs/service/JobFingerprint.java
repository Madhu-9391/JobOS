package com.jobos.jobs.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Identifies "the same posting" across sources: company + title + location, normalised. It errs on
 * the side of NOT merging - two genuinely different jobs shown separately is better than a real
 * opportunity silently hidden as a duplicate - so location is part of the key, and only spelling
 * variants of well-known Indian cities (the portals this was built for) are unified.
 */
public final class JobFingerprint {

    private static final Pattern LEGAL_SUFFIX =
            Pattern.compile("\\b(inc|llc|ltd|limited|pvt|private|corp|corporation|gmbh|co)\\b");
    private static final Pattern PARENTHETICAL = Pattern.compile("\\([^)]*\\)");
    private static final Map<String, String> CITY_ALIASES = Map.of(
            "bengaluru", "bangalore", "gurugram", "gurgaon", "bombay", "mumbai", "madras", "chennai",
            "calcutta", "kolkata", "new delhi", "delhi", "noida", "noida");

    private JobFingerprint() {
    }

    public static String of(String company, String title, String location) {
        String key = normalise(company, true) + "|" + normalise(title, false) + "|" + normaliseLocation(location);
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash).substring(0, 32);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    private static String normalise(String text, boolean stripLegalSuffix) {
        if (text == null) return "";
        String s = PARENTHETICAL.matcher(text.toLowerCase()).replaceAll(" ");
        if (stripLegalSuffix) s = LEGAL_SUFFIX.matcher(s).replaceAll(" ");
        return s.replaceAll("[^a-z0-9]+", " ").trim();
    }

    /** Only the first segment ("Bengaluru, Karnataka, India" -> "bangalore"), with city spellings unified. */
    private static String normaliseLocation(String location) {
        if (location == null || location.isBlank()) return "";
        String city = normalise(location.split("[,/|;]")[0], false);
        return CITY_ALIASES.getOrDefault(city, city);
    }
}
