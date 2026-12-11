package com.jobos.common.email;

import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class EmailService {

    private final JavaMailSender mailSender;

    @Value("${jobos.email.from-address:jobos@localhost}")
    private String fromAddress;

    /**
     * Sends an email. In dev this goes to MailHog (http://localhost:8025 — nothing leaves your
     * machine); in production, point spring.mail.* at Gmail SMTP with an App Password (free).
     * Deliberately synchronous. Callers may be an explicit user send action or a user-enabled
     * automation preference with recipient/domain safeguards and persisted outbound tracking.
     */
    public String send(String to, String subject, String htmlBody) {
        boolean transportStarted = false;
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, "UTF-8");
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(htmlBody, true);
            helper.setFrom(fromAddress);
            message.saveChanges();
            String messageId = message.getMessageID();
            transportStarted = true;
            mailSender.send(message);
            log.info("Email delivery accepted by SMTP transport. messageId={}", messageId);
            return messageId;
        } catch (Exception e) {
            log.warn("Email delivery failed ({})", e.getClass().getSimpleName());
            boolean uncertain = transportStarted && !(e instanceof org.springframework.mail.MailAuthenticationException);
            throw new EmailSendException(uncertain ? "SMTP acceptance could not be confirmed." : "Email delivery failed.", e, uncertain);
        }
    }

    public static class EmailSendException extends RuntimeException {
        private final boolean deliveryUncertain;
        public EmailSendException(String message, Throwable cause) {
            this(message, cause, false);
        }

        public EmailSendException(String message, Throwable cause, boolean deliveryUncertain) {
            super(message, cause);
            this.deliveryUncertain = deliveryUncertain;
        }

        public boolean isDeliveryUncertain() {
            return deliveryUncertain;
        }
    }
}
