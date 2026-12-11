package com.jobos.referral.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.referral.entity.Contact;
import com.jobos.referral.repository.ContactRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Uses a user-declared, API-key-backed business-contact provider. It does not scrape LinkedIn,
 * infer employee email formats, bypass sign-in, or claim guessed addresses are verified.
 * Validity is inherited from the provider's explicit verification status.
 */
@Service @RequiredArgsConstructor @Slf4j
public class EmployeeEmailDiscoveryService {
    private final RestClient.Builder restClientBuilder;
    private final ContactRepository contactRepository;
    @Value("${jobos.contacts.hunter-api-key:}") private String hunterApiKey;
    @Value("${jobos.contacts.hunter-base-url:https://api.hunter.io}") private String hunterBaseUrl;

    public List<Contact> discover(UUID userId, String company, String rawDomain) {
        String domain = normalizeDomain(rawDomain);
        if (hunterApiKey == null || hunterApiKey.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Employee email discovery requires an optional Hunter API key. No emails are guessed.");
        }
        JsonNode root;
        try {
            root = restClientBuilder.build().get()
                    .uri(hunterBaseUrl + "/v2/domain-search?domain={domain}&api_key={key}&limit=50", domain, hunterApiKey)
                    .retrieve().body(JsonNode.class);
        } catch (Exception ex) {
            log.warn("Contact discovery provider request failed for domain {} ({})", domain,
                    ex.getClass().getSimpleName());
            // Do not return provider exception text: upstream URLs may contain API credentials.
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Contact discovery provider is temporarily unavailable. Check the provider configuration and try again.");
        }
        JsonNode emails = root == null ? null : root.path("data").path("emails");
        if (emails == null || !emails.isArray()) return List.of();
        List<Contact> found = new ArrayList<>();
        for (JsonNode item : emails) {
            String email = item.path("value").asText("").trim().toLowerCase(Locale.ROOT);
            if (!email.matches("^[^\\s@]+@" + Pattern.quote(domain) + "$")) continue;
            // Prefer the current active record. A user may have archived an older duplicate;
            // reactivating that historical row while a newer active row exists would violate
            // the active-email uniqueness invariant introduced in V33.
            Contact existing = contactRepository.findFirstByUserIdAndEmailIgnoreCaseAndActiveTrue(userId, email)
                    .orElseGet(() -> contactRepository.findFirstByUserIdAndEmailIgnoreCase(userId, email).orElse(null));
            String first = item.path("first_name").asText("").trim();
            String last = item.path("last_name").asText("").trim();
            String name = (first + " " + last).trim();
            if (name.isBlank()) name = "Publicly listed employee";
            int confidence = Math.max(0, Math.min(100, item.path("confidence").asInt(0)));
            boolean verified = "valid".equalsIgnoreCase(item.path("verification").path("status").asText(""));
            Contact contact = existing != null ? existing : Contact.builder().userId(userId).company(company.trim()).name(name)
                    .role(blankToNull(item.path("position").asText(null))).email(email)
                    .linkedinUrl(blankToNull(item.path("linkedin").asText(null)))
                    .source(Contact.Source.HUNTER).emailVerified(verified)
                    .sourceUrl("https://hunter.io/domain-search").confidenceScore(BigDecimal.valueOf(confidence / 100.0))
                    .createdAt(Instant.now()).updatedAt(Instant.now()).active(true).build();
            if (existing != null) {
                if (existing.getName() == null || existing.getName().isBlank()) existing.setName(name);
                if (existing.getRole() == null) existing.setRole(blankToNull(item.path("position").asText(null)));
                if (existing.getLinkedinUrl() == null) existing.setLinkedinUrl(blankToNull(item.path("linkedin").asText(null)));
                existing.setEmailVerified(verified);
                existing.setActive(true);
                existing.setUpdatedAt(Instant.now());
                existing.setSource(Contact.Source.HUNTER);
                existing.setSourceUrl("https://hunter.io/domain-search");
                if (existing.getConfidenceScore() == null || existing.getConfidenceScore().doubleValue() < confidence / 100.0)
                    existing.setConfidenceScore(BigDecimal.valueOf(confidence / 100.0));
                contact = existing;
            }
            found.add(contactRepository.save(contact));
        }
        return found;
    }

    private String normalizeDomain(String raw) {
        String domain = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT)
                .replaceFirst("^https?://", "").replaceFirst("/.*$", "");
        if (!domain.matches("(?=.{1,253}$)([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid company domain, e.g. example.com");
        return domain;
    }
    private String blankToNull(String value) { return value == null || value.isBlank() ? null : value; }
}
