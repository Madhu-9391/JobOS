package com.jobos.referral;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.common.ai.AiHub;
import com.jobos.common.exception.AuthException;
import com.jobos.application.repository.ApplicationRepository;
import com.jobos.jobs.entity.Job;
import com.jobos.emailtracking.service.OutboundEmailService;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.referral.entity.Contact;
import com.jobos.referral.entity.ReferralEmail;
import com.jobos.referral.repository.ContactRepository;
import com.jobos.referral.repository.ReferralEmailRepository;
import com.jobos.referral.service.ReferralEmailService;
import com.jobos.resume.repository.ResumeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ReferralEmailServiceTest {

    private ContactRepository contactRepository;
    private ReferralEmailRepository referralEmailRepository;
    private OutboundEmailService outboundEmailService;
    private ApplicationRepository applicationRepository;
    private com.jobos.jobs.repository.JobRepository jobRepository;
    private ReferralEmailService referralEmailService;

    @BeforeEach
    void setUp() {
        contactRepository = mock(ContactRepository.class);
        referralEmailRepository = mock(ReferralEmailRepository.class);
        outboundEmailService = mock(OutboundEmailService.class);
        applicationRepository = mock(ApplicationRepository.class);
        jobRepository = mock(com.jobos.jobs.repository.JobRepository.class);

        referralEmailService = new ReferralEmailService(
                mock(AiHub.class),
                new ObjectMapper(),
                contactRepository,
                referralEmailRepository,
                applicationRepository,
                jobRepository,
                mock(ResumeRepository.class),
                outboundEmailService,
                mock(com.jobos.common.metrics.MetricsService.class),
                mock(com.jobos.notification.service.NotificationService.class),
                mock(com.jobos.beastmode.service.BeastModeRunProgressService.class)
        );
        ReflectionTestUtils.setField(referralEmailService, "publicBaseUrl", "http://localhost:8080");
    }

    @Test
    void sendThrowsWhenContactHasNoEmailOnFile() {
        UUID userId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();
        UUID referralId = UUID.randomUUID();

        ReferralEmail draft = ReferralEmail.builder()
                .id(referralId).contactId(contactId).status(ReferralEmail.Status.DRAFT)
                .subject("s").body("b").createdAt(Instant.now()).build();
        Contact contactWithNoEmail = Contact.builder()
                .id(contactId).userId(userId).company("Acme").name("Jane").email(null)
                .createdAt(Instant.now()).build();

        when(referralEmailRepository.findById(referralId)).thenReturn(Optional.of(draft));
        when(contactRepository.findByIdAndUserIdAndActiveTrue(contactId, userId)).thenReturn(Optional.of(contactWithNoEmail));

        assertThrows(AuthException.class,
                () -> referralEmailService.send(userId, referralId, "Subject", "Body"));
        verifyNoInteractions(outboundEmailService);
    }

    @Test
    void sendSucceedsAndMarksStatusSentWhenContactHasEmail() {
        UUID userId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();
        UUID referralId = UUID.randomUUID();

        ReferralEmail draft = ReferralEmail.builder()
                .id(referralId).contactId(contactId).status(ReferralEmail.Status.DRAFT)
                .trackingPixelId(UUID.randomUUID())
                .subject("s").body("b").createdAt(Instant.now()).build();
        Contact contact = Contact.builder()
                .id(contactId).userId(userId).company("Acme").name("Jane").email("jane@acme.com")
                .createdAt(Instant.now()).build();

        when(referralEmailRepository.findById(referralId)).thenReturn(Optional.of(draft));
        when(contactRepository.findByIdAndUserIdAndActiveTrue(contactId, userId)).thenReturn(Optional.of(contact));
        when(referralEmailRepository.claimDelivery(any(), any(), any(), any())).thenReturn(1);
        when(referralEmailRepository.finishDelivery(any(), any(), any(), any())).thenReturn(1);

        ReferralEmail result = referralEmailService.send(userId, referralId, "New subject", "New body");

        assertEquals(ReferralEmail.Status.SENT, result.getStatus());
        assertNotNull(result.getSentAt());
        verify(outboundEmailService).sendAndTrack(
                eq(userId), isNull(), eq(referralId), eq("REFERRAL"),
                eq("jane@acme.com"), eq("New subject"), any());
    }


    @Test
    void generateDraftRejectsAnApplicationOwnedByAnotherUser() {
        UUID userId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID applicationId = UUID.randomUUID();
        Contact contact = Contact.builder().id(contactId).userId(userId).company("Acme")
                .name("Jane").createdAt(Instant.now()).build();
        when(contactRepository.findByIdAndUserIdAndActiveTrue(contactId, userId)).thenReturn(Optional.of(contact));
        when(referralEmailRepository.findFirstByApplicationIdAndContactIdOrderByCreatedAtDesc(applicationId, contactId))
                .thenReturn(Optional.empty());
        when(jobRepository.findVisibleById(jobId, userId)).thenReturn(Optional.of(
                Job.builder().id(jobId).company("Acme").title("Engineer").description("Role").build()));
        when(applicationRepository.findByIdAndUserId(applicationId, userId)).thenReturn(Optional.empty());

        assertThrows(AuthException.class,
                () -> referralEmailService.generateDraft(userId, contactId, jobId, applicationId));
        verify(referralEmailRepository, never()).save(any());
    }

    @Test
    void generateDraftRejectsApplicationLinkedToDifferentJob() {
        UUID userId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID otherJobId = UUID.randomUUID();
        UUID applicationId = UUID.randomUUID();
        Contact contact = Contact.builder().id(contactId).userId(userId).company("Acme")
                .name("Jane").createdAt(Instant.now()).build();
        when(contactRepository.findByIdAndUserIdAndActiveTrue(contactId, userId)).thenReturn(Optional.of(contact));
        when(referralEmailRepository.findFirstByApplicationIdAndContactIdOrderByCreatedAtDesc(applicationId, contactId))
                .thenReturn(Optional.empty());
        when(jobRepository.findVisibleById(jobId, userId)).thenReturn(Optional.of(
                Job.builder().id(jobId).company("Acme").title("Engineer").description("Role").build()));
        when(applicationRepository.findByIdAndUserId(applicationId, userId)).thenReturn(Optional.of(
                com.jobos.application.entity.Application.builder().id(applicationId).userId(userId).jobId(otherJobId).build()));

        AuthException error = assertThrows(AuthException.class,
                () -> referralEmailService.generateDraft(userId, contactId, jobId, applicationId));
        assertEquals("REFERRAL_JOB_MISMATCH", error.getErrorCode());
    }

    @Test
    void sendRejectsReferralLinkedToAnotherUsersApplication() {
        UUID userId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();
        UUID referralId = UUID.randomUUID();
        UUID applicationId = UUID.randomUUID();
        ReferralEmail draft = ReferralEmail.builder().id(referralId).contactId(contactId)
                .applicationId(applicationId).status(ReferralEmail.Status.DRAFT)
                .subject("s").body("b").createdAt(Instant.now()).build();
        Contact contact = Contact.builder().id(contactId).userId(userId).company("Acme")
                .name("Jane").email("jane@acme.com").createdAt(Instant.now()).build();
        when(referralEmailRepository.findById(referralId)).thenReturn(Optional.of(draft));
        when(contactRepository.findByIdAndUserIdAndActiveTrue(contactId, userId)).thenReturn(Optional.of(contact));
        when(applicationRepository.findByIdAndUserId(applicationId, userId)).thenReturn(Optional.empty());

        assertThrows(AuthException.class, () -> referralEmailService.send(userId, referralId, "Subject", "Body"));
        verifyNoInteractions(outboundEmailService);
    }

    @Test
    void sendFailureIsPersistedAsFailedAndDoesNotReportSent() {
        UUID userId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();
        UUID referralId = UUID.randomUUID();
        ReferralEmail draft = ReferralEmail.builder()
                .id(referralId).contactId(contactId).status(ReferralEmail.Status.DRAFT)
                .trackingPixelId(UUID.randomUUID()).subject("s").body("b")
                .createdAt(Instant.now()).build();
        Contact contact = Contact.builder().id(contactId).userId(userId).company("Acme")
                .name("Jane").email("jane@acme.com").createdAt(Instant.now()).build();
        when(referralEmailRepository.findById(referralId)).thenReturn(Optional.of(draft));
        when(contactRepository.findByIdAndUserIdAndActiveTrue(contactId, userId)).thenReturn(Optional.of(contact));
        when(referralEmailRepository.claimDelivery(any(), any(), any(), any())).thenReturn(1);
        when(referralEmailRepository.finishDelivery(any(), any(), any(), any())).thenReturn(1);
        doThrow(new com.jobos.common.email.EmailService.EmailSendException("mail unavailable", new RuntimeException()))
                .when(outboundEmailService).sendAndTrack(eq(userId), isNull(), eq(referralId), eq("REFERRAL"),
                        eq("jane@acme.com"), eq("Subject"), any());

        ReferralEmail result = referralEmailService.send(userId, referralId, "Subject", "Body");

        assertEquals(ReferralEmail.Status.FAILED, result.getStatus());
        assertNull(result.getSentAt());
        verify(referralEmailRepository).finishDelivery(eq(referralId), eq(ReferralEmail.Status.FAILED), isNull(), any());
    }

    @Test
    void uncertainDeliveryAndConcurrentClaimCannotSendAnotherEmail() {
        UUID user = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();
        var draft = ReferralEmail.builder().id(id).contactId(contactId).status(ReferralEmail.Status.DRAFT)
                .trackingPixelId(UUID.randomUUID()).build();
        var contact = Contact.builder().id(contactId).userId(user).email("test@example.invalid").build();
        when(referralEmailRepository.findById(id)).thenReturn(Optional.of(draft));
        when(contactRepository.findByIdAndUserIdAndActiveTrue(contactId, user)).thenReturn(Optional.of(contact));
        when(referralEmailRepository.claimDelivery(id, user, "Subject", "Body")).thenReturn(0, 1);
        var conflict = assertThrows(AuthException.class, () -> referralEmailService.send(user, id, "Subject", "Body"));
        assertEquals("REFERRAL_ALREADY_CLAIMED", conflict.getErrorCode());
        verifyNoInteractions(outboundEmailService);

        when(referralEmailRepository.finishDelivery(eq(id), eq(ReferralEmail.Status.SEND_UNCONFIRMED), isNull(), any())).thenReturn(1);
        doThrow(new com.jobos.common.email.EmailService.EmailSendException("unknown", null, true))
                .when(outboundEmailService).sendAndTrack(eq(user), isNull(), eq(id), eq("REFERRAL"), any(), any(), any());
        assertEquals(ReferralEmail.Status.SEND_UNCONFIRMED, referralEmailService.send(user, id, "Subject", "Body").getStatus());
        assertEquals(ReferralEmail.Status.SEND_UNCONFIRMED, referralEmailService.send(user, id, "Subject", "Body").getStatus());
        verify(outboundEmailService, times(1)).sendAndTrack(eq(user), isNull(), eq(id), eq("REFERRAL"), any(), any(), any());
        assertNull(draft.getSentAt());
    }

    @Test
    void recordOpenOnlyFlipsStatusWhenCurrentlySent() {
        UUID pixelId = UUID.randomUUID();
        ReferralEmail draftStatus = ReferralEmail.builder()
                .id(UUID.randomUUID()).status(ReferralEmail.Status.DRAFT).trackingPixelId(pixelId)
                .subject("s").body("b").createdAt(Instant.now()).build();

        when(referralEmailRepository.findByTrackingPixelId(pixelId)).thenReturn(Optional.of(draftStatus));

        referralEmailService.recordOpen(pixelId);

        // A DRAFT (never sent) should NOT be flippable to OPENED just by a stray pixel hit.
        verify(referralEmailRepository, never()).save(any());
    }
}
