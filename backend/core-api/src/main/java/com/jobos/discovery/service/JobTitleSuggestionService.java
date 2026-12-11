package com.jobos.discovery.service;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/** Produces transparent, bounded search aliases; it never changes the user's original target title. */
public final class JobTitleSuggestionService {
    private JobTitleSuggestionService() {}

    public static List<String> suggest(String rawTitle) {
        String title = rawTitle == null ? "" : rawTitle.trim().replaceAll("\\s+", " ");
        if (title.length() < 2 || title.length() > 100) throw new IllegalArgumentException("Enter a job title between 2 and 100 characters.");
        String lower = title.toLowerCase(Locale.ROOT);
        LinkedHashSet<String> titles = new LinkedHashSet<>();
        titles.add(title);
        var words = java.util.Arrays.asList(lower.split("[^a-z0-9]+"));
        if (words.contains("java") && (words.contains("developer") || words.contains("engineer"))) {
            titles.addAll(List.of("Java Full Stack Developer", "Full Stack Developer", "Software Engineer", "Junior Software Engineer", "Junior Java Developer"));
        } else if (lower.contains("full stack")) {
            titles.addAll(List.of("Full Stack Developer", "Software Engineer", "Backend Developer", "Frontend Developer", "Java Full Stack Developer"));
        } else if (lower.contains("frontend")) {
            titles.addAll(List.of("Frontend Developer", "React Developer", "UI Engineer", "Software Engineer", "Junior Frontend Developer"));
        } else if (lower.contains("backend")) {
            titles.addAll(List.of("Backend Developer", "Software Engineer", "API Developer", "Java Developer", "Junior Backend Developer"));
        } else if (words.contains("javascript") && (words.contains("developer") || words.contains("engineer"))) {
            titles.addAll(List.of("JavaScript Engineer", "JavaScript Developer"));
        } else if (lower.equals("data analyst")) {
            titles.addAll(List.of("Data Analyst", "Data Engineer", "Business Intelligence Analyst", "Junior Data Analyst", "Analytics Engineer"));
        }
        var seen = new java.util.HashSet<String>();
        return titles.stream().filter(value -> seen.add(value.toLowerCase(Locale.ROOT))).limit(8).toList();
    }
}
