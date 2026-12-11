package com.jobos.referral.controller;

import com.jobos.referral.dto.AddContactRequest;
import com.jobos.referral.dto.ContactResponse;
import com.jobos.referral.entity.Contact;
import com.jobos.referral.service.ContactService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/contacts")
@RequiredArgsConstructor
public class ContactController {
    @org.springframework.beans.factory.annotation.Value("${jobos.performance.coalesce-reads:false}")
    private boolean coalesceReads;
    @org.springframework.beans.factory.annotation.Value("${jobos.contacts.sql-read.enabled:false}")
    private boolean sqlRead;
    @org.springframework.beans.factory.annotation.Autowired
    private com.jobos.referral.service.ContactReadService readService;
    private record ContactKey(UUID userId,String company) {}
    private final com.jobos.common.performance.ReadCoalescer<ContactKey,ResponseEntity<List<ContactResponse>>> contactReads = new com.jobos.common.performance.ReadCoalescer<>();

    private final ContactService contactService;
    private final com.jobos.referral.service.EmployeeEmailDiscoveryService discoveryService;

    @PostMapping("/discover")
    public ResponseEntity<List<ContactResponse>> discover(Authentication authentication,
            @Valid @RequestBody com.jobos.referral.dto.DiscoverContactsRequest request) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(discoveryService.discover(userId, request.company(), request.domain())
                .stream().map(this::toResponse).toList());
    }

    @PostMapping
    public ResponseEntity<ContactResponse> add(Authentication authentication, @Valid @RequestBody AddContactRequest request) {
        UUID userId = (UUID) authentication.getPrincipal();
        Contact contact = contactService.addContact(
                userId, request.company(), request.name(), request.role(), request.email(), request.linkedinUrl());
        return ResponseEntity.ok(toResponse(contact));
    }

    @PutMapping("/{contactId}")
    public ResponseEntity<ContactResponse> update(Authentication authentication,
            @PathVariable UUID contactId, @Valid @RequestBody AddContactRequest request) {
        UUID userId = (UUID) authentication.getPrincipal();
        Contact contact = contactService.updateContact(userId, contactId, request.company(), request.name(),
                request.role(), request.email(), request.linkedinUrl());
        return ResponseEntity.ok(toResponse(contact));
    }

    @DeleteMapping("/{contactId}")
    public ResponseEntity<Void> archive(Authentication authentication, @PathVariable UUID contactId) {
        UUID userId = (UUID) authentication.getPrincipal();
        contactService.archiveContact(userId, contactId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping
    public ResponseEntity<List<ContactResponse>> list(
            Authentication authentication,
            @RequestParam(required = false) String company
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        var key = new ContactKey(userId,company);
        return coalesceReads ? contactReads.read(key,() -> readContacts(userId,company)) : readContacts(userId,company);
    }
    private ResponseEntity<List<ContactResponse>> readContacts(UUID userId,String company) {
        if (sqlRead) return ResponseEntity.ok(readService.list(userId,company));
        List<Contact> contacts = company != null
                ? contactService.findByCompanyFuzzy(userId, company)
                : contactService.listForUser(userId);
        return ResponseEntity.ok(contacts.stream().map(this::toResponse).toList());
    }

    private ContactResponse toResponse(Contact contact) {
        return new ContactResponse(
                contact.getId(), contact.getCompany(), contact.getName(), contact.getRole(),
                contact.getEmail(), contact.getLinkedinUrl(), contact.getSource().name(),
                contact.getConfidenceScore(), contact.getCreatedAt(), contact.isEmailVerified(), contact.getSourceUrl()
        );
    }
}
