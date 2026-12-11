package com.jobos.referral.service;

import com.jobos.common.exception.AuthException;
import com.jobos.referral.entity.Contact;
import com.jobos.referral.repository.ContactRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Maintains user-owned contacts. Archiving is intentionally soft: referral emails and
 * application history must remain available after a contact is removed from the active list.
 */
@Service
@RequiredArgsConstructor
public class ContactService {

    private final ContactRepository contactRepository;

    @Transactional
    public Contact addContact(UUID userId, String company, String name, String role,
                              String email, String linkedinUrl) {
        String normalizedEmail = normalizeEmail(email);
        if (normalizedEmail != null && contactRepository.existsByUserIdAndEmailIgnoreCaseAndActiveTrue(userId, normalizedEmail)) {
            throw new AuthException("CONTACT_ALREADY_EXISTS", "A contact with this email already exists in your contacts");
        }

        Instant now = Instant.now();
        Contact contact = Contact.builder()
                .userId(userId)
                .company(required(company, "company"))
                .name(required(name, "name"))
                .role(normalizeOptional(role))
                .email(normalizedEmail)
                .linkedinUrl(normalizeOptional(linkedinUrl))
                .source(Contact.Source.MANUAL)
                .confidenceScore(java.math.BigDecimal.valueOf(normalizedEmail != null ? 0.8 : 0.4))
                .createdAt(now)
                .updatedAt(now)
                .active(true)
                .build();
        return contactRepository.save(contact);
    }

    @Transactional
    public Contact updateContact(UUID userId, UUID contactId, String company, String name, String role,
                                 String email, String linkedinUrl) {
        Contact contact = getOwned(userId, contactId);
        String normalizedEmail = normalizeEmail(email);
        boolean emailChanged = !Objects.equals(normalizeEmail(contact.getEmail()), normalizedEmail);

        if (emailChanged && normalizedEmail != null
                && contactRepository.existsByUserIdAndEmailIgnoreCaseAndActiveTrue(userId, normalizedEmail)) {
            throw new AuthException("CONTACT_ALREADY_EXISTS", "Another active contact already uses this email address");
        }

        contact.setCompany(required(company, "company"));
        contact.setName(required(name, "name"));
        contact.setRole(normalizeOptional(role));
        contact.setEmail(normalizedEmail);
        contact.setLinkedinUrl(normalizeOptional(linkedinUrl));
        if (emailChanged) {
            // A user-edited address is not provider-verified merely because the previous one was.
            contact.setEmailVerified(false);
            if (normalizedEmail != null) {
                contact.setSource(Contact.Source.USER_PROVIDED);
                contact.setConfidenceScore(java.math.BigDecimal.valueOf(0.6));
                contact.setSourceUrl(null);
            }
        }
        contact.setUpdatedAt(Instant.now());
        return contactRepository.save(contact);
    }

    @Transactional
    public void archiveContact(UUID userId, UUID contactId) {
        Contact contact = getOwned(userId, contactId);
        contact.setActive(false);
        contact.setUpdatedAt(Instant.now());
        contactRepository.save(contact);
    }

    @Transactional(readOnly = true)
    public List<Contact> listForUser(UUID userId) {
        return contactRepository.findByUserIdAndActiveTrueOrderByCreatedAtDesc(userId);
    }

    @Transactional(readOnly = true)
    public List<Contact> findByCompanyFuzzy(UUID userId, String company) {
        return contactRepository.findByUserIdAndCompanyFuzzy(userId, company);
    }

    @Transactional(readOnly = true)
    public Contact getOwned(UUID userId, UUID contactId) {
        return contactRepository.findByIdAndUserIdAndActiveTrue(contactId, userId)
                .orElseThrow(() -> new AuthException("CONTACT_NOT_FOUND", "Contact not found"));
    }

    private String normalizeEmail(String email) {
        String normalized = normalizeOptional(email);
        return normalized == null ? null : normalized.toLowerCase(Locale.ROOT);
    }

    private String normalizeOptional(String value) {
        if (value == null || value.isBlank()) return null;
        return value.trim();
    }

    private String required(String value, String field) {
        String normalized = normalizeOptional(value);
        if (normalized == null) throw new AuthException("INVALID_CONTACT", "Enter a valid " + field);
        return normalized;
    }
}
