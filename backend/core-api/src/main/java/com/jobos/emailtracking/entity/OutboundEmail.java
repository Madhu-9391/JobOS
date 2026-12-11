package com.jobos.emailtracking.entity;
import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;
import java.util.UUID;
@Entity @Table(name="outbound_emails") @Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class OutboundEmail {
 @Id @GeneratedValue private UUID id;
 @Column(name="user_id",nullable=false) private UUID userId;
 @Column(name="application_id") private UUID applicationId;
 @Column(name="referral_email_id") private UUID referralEmailId;
 @Column(name="email_type",nullable=false) private String emailType;
 @Column(name="to_email",nullable=false) private String toEmail;
 @Column(nullable=false) private String subject;
 @Column(name="message_id") private String messageId;
 @Column(name="sent_at",nullable=false) private Instant sentAt;
}
