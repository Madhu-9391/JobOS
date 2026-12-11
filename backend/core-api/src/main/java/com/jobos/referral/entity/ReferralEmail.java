package com.jobos.referral.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "referral_emails")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReferralEmail {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "contact_id", nullable = false)
    private UUID contactId;

    @Column(name = "application_id")
    private UUID applicationId;

    @Column(nullable = false, length = 500)
    private String subject;

    @Column(nullable = false, columnDefinition = "text")
    private String body;

    @Enumerated(EnumType.STRING)
    @Builder.Default
    @Column(nullable = false)
    private Status status = Status.DRAFT;

    @Column(name = "tracking_pixel_id", nullable = false)
    @Builder.Default
    private UUID trackingPixelId = UUID.randomUUID();

    @Column(name = "sent_at")
    private Instant sentAt;

    @Column(name = "opened_at")
    private Instant openedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public enum Status {
        DRAFT, SENT, DELIVERED, OPENED, REPLIED, FAILED, SEND_UNCONFIRMED
    }
}
