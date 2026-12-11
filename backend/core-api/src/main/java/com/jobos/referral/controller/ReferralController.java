package com.jobos.referral.controller;

import com.jobos.referral.dto.*;
import com.jobos.referral.entity.ReferralEmail;
import com.jobos.referral.repository.ContactRepository;
import com.jobos.referral.repository.ReferralEmailRepository;
import com.jobos.referral.service.ReferralEmailService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/referrals")
@RequiredArgsConstructor
public class ReferralController {

    private final ReferralEmailService referralEmailService;
    private final ReferralEmailRepository referralEmailRepository;
    private final ContactRepository contactRepository;

    @PostMapping("/draft")
    public ResponseEntity<ReferralEmailResponse> generateDraft(
            Authentication authentication,
            @Valid @RequestBody GenerateReferralDraftRequest request
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        ReferralEmail draft = referralEmailService.generateDraft(
                userId, request.contactId(), request.jobId(), request.applicationId());
        return ResponseEntity.ok(toResponse(draft));
    }

    /** Sends the (possibly edited) draft — always a deliberate, reviewed user action. */
    @PostMapping("/{referralId}/send")
    public ResponseEntity<ReferralEmailResponse> send(
            Authentication authentication,
            @PathVariable UUID referralId,
            @Valid @RequestBody SendReferralRequest request
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        ReferralEmail sent = referralEmailService.send(userId, referralId, request.subject(), request.body());
        return ResponseEntity.ok(toResponse(sent));
    }

    @GetMapping("/by-application/{applicationId}")
    public ResponseEntity<List<ReferralEmailResponse>> byApplication(Authentication authentication, @PathVariable UUID applicationId) {
        UUID userId = (UUID) authentication.getPrincipal();
        List<ReferralEmailResponse> response = referralEmailRepository
                .findByApplicationIdAndContact_UserIdOrderByCreatedAtDesc(applicationId, userId)
                .stream().map(this::toResponse).toList();
        return ResponseEntity.ok(response);
    }

    private ReferralEmailResponse toResponse(ReferralEmail email) {
        String contactName = contactRepository.findById(email.getContactId())
                .map(c -> c.getName()).orElse("Unknown");
        return new ReferralEmailResponse(
                email.getId(), email.getContactId(), contactName, email.getApplicationId(),
                email.getSubject(), email.getBody(), email.getStatus().name(),
                email.getSentAt(), email.getOpenedAt()
        );
    }
}
