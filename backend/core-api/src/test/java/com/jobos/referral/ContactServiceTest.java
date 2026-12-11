package com.jobos.referral;

import com.jobos.common.exception.AuthException;
import com.jobos.referral.entity.Contact;
import com.jobos.referral.repository.ContactRepository;
import com.jobos.referral.service.ContactService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ContactServiceTest {

    private ContactRepository repository;
    private ContactService service;

    @BeforeEach
    void setUp() {
        repository = mock(ContactRepository.class);
        service = new ContactService(repository);
        when(repository.save(any(Contact.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void addContactNormalizesUserInputAndMarksContactActive() {
        UUID userId = UUID.randomUUID();
        when(repository.existsByUserIdAndEmailIgnoreCaseAndActiveTrue(userId, "jane@example.com"))
                .thenReturn(false);

        Contact saved = service.addContact(userId, " Acme ", " Jane Doe ", " Engineer ",
                " Jane@Example.com ", " https://linkedin.com/in/jane ");

        assertEquals("Acme", saved.getCompany());
        assertEquals("Jane Doe", saved.getName());
        assertEquals("jane@example.com", saved.getEmail());
        assertTrue(saved.isActive());
        assertNotNull(saved.getUpdatedAt());
    }

    @Test
    void addContactRejectsDuplicateActiveEmail() {
        UUID userId = UUID.randomUUID();
        when(repository.existsByUserIdAndEmailIgnoreCaseAndActiveTrue(userId, "jane@example.com"))
                .thenReturn(true);

        AuthException error = assertThrows(AuthException.class,
                () -> service.addContact(userId, "Acme", "Jane", null, "jane@example.com", null));

        assertEquals("CONTACT_ALREADY_EXISTS", error.getErrorCode());
        verify(repository, never()).save(any());
    }

    @Test
    void editingEmailClearsProviderVerificationAndChangesSource() {
        UUID userId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();
        Contact existing = Contact.builder().id(contactId).userId(userId).company("Acme").name("Jane")
                .email("old@acme.com").emailVerified(true).source(Contact.Source.HUNTER)
                .confidenceScore(BigDecimal.valueOf(0.99)).sourceUrl("https://hunter.io")
                .createdAt(Instant.now()).updatedAt(Instant.now()).active(true).build();
        when(repository.findByIdAndUserIdAndActiveTrue(contactId, userId)).thenReturn(Optional.of(existing));
        when(repository.existsByUserIdAndEmailIgnoreCaseAndActiveTrue(userId, "new@acme.com")).thenReturn(false);

        Contact updated = service.updateContact(userId, contactId, "Acme Inc", "Jane Doe", "Engineer",
                "new@acme.com", "https://linkedin.com/in/jane");

        assertEquals("new@acme.com", updated.getEmail());
        assertFalse(updated.isEmailVerified());
        assertEquals(Contact.Source.USER_PROVIDED, updated.getSource());
        assertNull(updated.getSourceUrl());
        assertEquals(BigDecimal.valueOf(0.6), updated.getConfidenceScore());
    }

    @Test
    void archiveIsSoftAndPreservesTheContactRecord() {
        UUID userId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();
        Contact existing = Contact.builder().id(contactId).userId(userId).company("Acme").name("Jane")
                .createdAt(Instant.now()).updatedAt(Instant.now()).active(true).build();
        when(repository.findByIdAndUserIdAndActiveTrue(contactId, userId)).thenReturn(Optional.of(existing));

        service.archiveContact(userId, contactId);

        assertFalse(existing.isActive());
        verify(repository).save(existing);
    }

    @Test
    void listForUserOnlyReturnsActiveContacts() {
        UUID userId = UUID.randomUUID();
        when(repository.findByUserIdAndActiveTrueOrderByCreatedAtDesc(userId)).thenReturn(java.util.List.of());

        assertTrue(service.listForUser(userId).isEmpty());
        verify(repository).findByUserIdAndActiveTrueOrderByCreatedAtDesc(userId);
    }

    @Test
    void cannotEditAnotherUsersOrArchivedContact() {
        UUID ownerId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();
        when(repository.findByIdAndUserIdAndActiveTrue(contactId, otherUserId)).thenReturn(Optional.empty());

        assertThrows(AuthException.class,
                () -> service.updateContact(otherUserId, contactId, "Acme", "Jane", null, null, null));
    }
}
