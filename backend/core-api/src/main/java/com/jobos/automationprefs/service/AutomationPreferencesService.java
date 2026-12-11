package com.jobos.automationprefs.service;

import com.jobos.automationprefs.dto.*;
import com.jobos.automationprefs.entity.UserAutomationPreferences;
import com.jobos.automationprefs.repository.UserAutomationPreferencesRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

@Service @RequiredArgsConstructor
public class AutomationPreferencesService {
    private final UserAutomationPreferencesRepository repository;
    private final com.jobos.application.repository.ApplicationEventRepository applicationEventRepository;

    @Transactional(readOnly = true)
    public UserAutomationPreferences getEntity(UUID userId) {
        return repository.findById(userId).orElseGet(() -> UserAutomationPreferences.builder().userId(userId).build());
    }
    @Transactional(readOnly = true)
    public AutomationPreferencesResponse get(UUID userId) { return toResponse(getEntity(userId)); }

    @Transactional
    public AutomationPreferencesResponse update(UUID userId, AutomationPreferencesRequest request) {
        String normalized = normalizeDomains(request.allowedAutoSubmitDomains());
        UserAutomationPreferences p = repository.findByUserIdForUpdate(userId)
                .orElseGet(() -> UserAutomationPreferences.builder().userId(userId).build());
        p.setAutoDiscoverContacts(request.autoDiscoverContacts());
        p.setAutoSendReferrals(request.autoSendReferrals());
        p.setAutoSendFollowups(request.autoSendFollowups());
        p.setAutoSubmitApplications(request.autoSubmitApplications());
        p.setAllowedAutoSubmitDomains(normalized);
        p.setCompanyDomainMappings(normalizeCompanyMappings(request.companyDomainMappings()));
        p.setMaxAutoSubmissionsPerDay(Math.max(1, Math.min(25, request.maxAutoSubmissionsPerDay())));
        p.setUpdatedAt(Instant.now());
        return toResponse(repository.save(p));
    }

    public boolean mayAutoSubmit(UUID userId, String company, String url) {
        UserAutomationPreferences p = getEntity(userId);
        if (!isDomainAndFeatureAllowed(p, company, url)) return false;
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        int reservations = today.equals(p.getAutoSubmissionReservedOn())
                ? p.getAutoSubmissionReservations() : 0;
        java.time.Instant dayStart = today.atStartOfDay().toInstant(java.time.ZoneOffset.UTC);
        long confirmed = applicationEventRepository.countAutomatedSubmissionsSince(userId, dayStart);
        return Math.max(reservations, (int) Math.min(Integer.MAX_VALUE, confirmed)) < p.getMaxAutoSubmissionsPerDay();
    }

    /**
     * Atomically reserve a user's daily auto-submit slot. Call this once immediately before
     * the browser automation side effect; concurrent workers serialize on the preferences row.
     */
    @Transactional
    public boolean reserveAutoSubmission(UUID userId, String company, String url) {
        UserAutomationPreferences p = repository.findByUserIdForUpdate(userId).orElse(null);
        if (p == null || !isDomainAndFeatureAllowed(p, company, url)) return false;

        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        if (!today.equals(p.getAutoSubmissionReservedOn())) {
            p.setAutoSubmissionReservedOn(today);
            p.setAutoSubmissionReservations(0);
        }
        java.time.Instant dayStart = today.atStartOfDay().toInstant(java.time.ZoneOffset.UTC);
        long confirmed = applicationEventRepository.countAutomatedSubmissionsSince(userId, dayStart);
        int used = Math.max(p.getAutoSubmissionReservations(), (int) Math.min(Integer.MAX_VALUE, confirmed));
        if (used >= p.getMaxAutoSubmissionsPerDay()) return false;

        p.setAutoSubmissionReservations(used + 1);
        p.setUpdatedAt(Instant.now());
        repository.save(p);
        return true;
    }

    /** Re-check opt-in, allowlist and a live reservation immediately before the browser side effect. */
    @Transactional(readOnly = true)
    public boolean isReservedAutoSubmitAllowed(UUID userId, String company, String url) {
        UserAutomationPreferences p = getEntity(userId);
        if (!isDomainAndFeatureAllowed(p, company, url)) return false;
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        if (!today.equals(p.getAutoSubmissionReservedOn())) return false;
        java.time.Instant dayStart = today.atStartOfDay().toInstant(java.time.ZoneOffset.UTC);
        long confirmed = applicationEventRepository.countAutomatedSubmissionsSince(userId, dayStart);
        return p.getAutoSubmissionReservations() > confirmed;
    }

    /** Release a slot only when the browser explicitly confirms it never attempted submission. */
    @Transactional
    public void releaseAutoSubmissionReservation(UUID userId) {
        UserAutomationPreferences p = repository.findByUserIdForUpdate(userId).orElse(null);
        if (p == null) return;
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        if (today.equals(p.getAutoSubmissionReservedOn()) && p.getAutoSubmissionReservations() > 0) {
            p.setAutoSubmissionReservations(p.getAutoSubmissionReservations() - 1);
            p.setUpdatedAt(Instant.now());
            repository.save(p);
        }
    }

    private boolean isDomainAndFeatureAllowed(UserAutomationPreferences p, String company, String url) {
        if (!p.isAutoSubmitApplications() || url == null
                || com.jobos.jobs.service.LinkedInJobLink.requiresManualHandoff(url)) return false;
        String employerDomain = resolveCompanyDomain(p.getUserId(), company, url);
        if (employerDomain == null || !isDomainAllowed(employerDomain, p.getAllowedAutoSubmitDomains())) return false;
        String host;
        try { host = java.net.URI.create(url).getHost(); } catch (Exception e) { return false; }
        if (host == null) return false;
        final String normalizedHost = host.toLowerCase(Locale.ROOT);
        boolean employerHost = normalizedHost.equals(employerDomain) || normalizedHost.endsWith("." + employerDomain);
        boolean knownAtsHost = Arrays.stream(new String[]{"greenhouse.io", "lever.co", "ashbyhq.com",
                "workdayjobs.com", "myworkdayjobs.com", "smartrecruiters.com"})
                .anyMatch(ats -> normalizedHost.equals(ats) || normalizedHost.endsWith("." + ats));
        return employerHost || knownAtsHost;
    }

    private boolean isDomainAllowed(String candidate, String configuredDomains) {
        return Arrays.stream(Objects.toString(configuredDomains, "").split(","))
                .map(String::trim).filter(value -> !value.isBlank())
                .anyMatch(domain -> candidate.equals(domain) || candidate.endsWith("." + domain));
    }

    public String resolveCompanyDomain(UUID userId, String company, String applyUrl) {
        UserAutomationPreferences p = getEntity(userId);
        if (company != null) {
            for (String line : Objects.toString(p.getCompanyDomainMappings(), "").split("[\\r\\n;]+")) {
                String[] pair = line.split("=", 2);
                if (pair.length == 2 && pair[0].trim().equalsIgnoreCase(company.trim())) {
                    return normalizeSingleDomain(pair[1]);
                }
            }
        }
        try {
            String host = java.net.URI.create(applyUrl).getHost();
            if (host == null) return null;
            host = host.toLowerCase(Locale.ROOT).replaceFirst("^www\\.", "");
            host = host.replaceFirst("^(careers|career|jobs|apply)\\.", "");
            if (Arrays.stream(new String[]{"greenhouse.io", "lever.co", "ashbyhq.com", "workdayjobs.com", "myworkdayjobs.com", "smartrecruiters.com", "linkedin.com", "indeed.com", "naukri.com"}).anyMatch(host::endsWith)) return null;
            return normalizeSingleDomain(host);
        } catch (Exception ignored) { return null; }
    }

    private String normalizeCompanyMappings(String raw) {
        if (raw == null || raw.isBlank()) return "";
        List<String> normalized = new ArrayList<>();
        for (String line : raw.split("[\\r\\n;]+")) {
            if (line.isBlank()) continue;
            String[] pair = line.split("=", 2);
            if (pair.length != 2 || pair[0].isBlank()) throw new IllegalArgumentException("Company domain entries must use Company Name=example.com");
            normalized.add(pair[0].trim() + "=" + normalizeSingleDomain(pair[1]));
        }
        return String.join("\n", normalized);
    }

    private String normalizeSingleDomain(String raw) {
        String d = Objects.toString(raw, "").trim().toLowerCase(Locale.ROOT).replaceFirst("^https?://", "").replaceFirst("^www\\.", "").replaceFirst("/.*$", "");
        if (!Pattern.matches("(?=.{1,253}$)([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,}", d)) throw new IllegalArgumentException("Invalid company email domain: " + raw);
        return d;
    }

    private String normalizeDomains(String raw) {
        if (raw == null || raw.isBlank()) return "";
        LinkedHashSet<String> domains = new LinkedHashSet<>();
        for (String item : raw.split("[,\\s]+")) {
            String d = item.trim().toLowerCase(Locale.ROOT).replaceFirst("^https?://", "").replaceFirst("^www\\.", "");
            d = d.replaceFirst("/.*$", "");
            if (d.isBlank()) continue;
            if (!Pattern.matches("(?=.{1,253}$)[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?", d) || d.contains(".."))
                throw new IllegalArgumentException("Invalid auto-submit domain: " + item);
            domains.add(d);
        }
        return String.join(",", domains);
    }
    private AutomationPreferencesResponse toResponse(UserAutomationPreferences p) {
        return new AutomationPreferencesResponse(p.isAutoDiscoverContacts(), p.isAutoSendReferrals(), p.isAutoSendFollowups(),
                p.isAutoSubmitApplications(), p.getAllowedAutoSubmitDomains(), p.getMaxAutoSubmissionsPerDay(),
                p.getCompanyDomainMappings(), p.getUpdatedAt());
    }
}
