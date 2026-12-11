package com.jobos.emailtracking.entity;
import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;
import java.util.UUID;
@Entity @Table(name="recruiter_replies") @Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class RecruiterReply {
 @Id @GeneratedValue private UUID id;
 @Column(name="user_id",nullable=false) private UUID userId;
 @Column(name="outbound_email_id") private UUID outboundEmailId;
 @Column(name="application_id") private UUID applicationId;
 @Column(name="referral_email_id") private UUID referralEmailId;
 @Column(name="external_message_id",nullable=false,unique=true) private String externalMessageId;
 @Column(name="from_email",nullable=false) private String fromEmail;
 private String subject;
 @Column(columnDefinition="text") private String body;
 @Column(name="received_at",nullable=false) private Instant receivedAt;
 @Column(name="created_at",nullable=false) private Instant createdAt;
}
