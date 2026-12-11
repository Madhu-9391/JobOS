package com.jobos.emailtracking.service;
import com.jobos.common.email.EmailService;
import com.jobos.emailtracking.entity.OutboundEmail;
import com.jobos.emailtracking.repository.OutboundEmailRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.UUID;
@Service @RequiredArgsConstructor
public class OutboundEmailService {
 private final EmailService emailService;
 private final OutboundEmailRepository repository;
 @Transactional(noRollbackFor = EmailService.EmailSendException.class)
 public OutboundEmail sendAndTrack(UUID userId, UUID applicationId, UUID referralEmailId, String type,
                                   String to, String subject, String body) {
  String messageId = emailService.send(to, subject, body);
  return repository.save(OutboundEmail.builder().userId(userId).applicationId(applicationId)
    .referralEmailId(referralEmailId).emailType(type).toEmail(to).subject(subject)
    .messageId(messageId).sentAt(Instant.now()).build());
 }
}
