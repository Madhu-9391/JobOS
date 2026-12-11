package com.jobos.emailtracking.service;

import com.jobos.application.service.ApplicationService;
import com.jobos.emailtracking.entity.OutboundEmail;
import com.jobos.emailtracking.entity.RecruiterReply;
import com.jobos.emailtracking.repository.OutboundEmailRepository;
import com.jobos.emailtracking.repository.RecruiterReplyRepository;
import com.jobos.notification.service.NotificationService;
import com.jobos.referral.entity.ReferralEmail;
import com.jobos.referral.repository.ReferralEmailRepository;
import jakarta.mail.*;
import jakarta.mail.search.FlagTerm;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import java.io.InputStream;
import java.time.Instant;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Optional IMAP inbox synchronizer. Requires a mailbox/app password supplied by the owner. */
@Service @RequiredArgsConstructor @Slf4j
public class InboundReplySyncService {
    private final OutboundEmailRepository outboundRepository;
    private final RecruiterReplyRepository replyRepository;
    private final ReferralEmailRepository referralRepository;
    private final ApplicationService applicationService;
    private final NotificationService notificationService;
    @Value("${jobos.email.imap.host:}") private String host;
    @Value("${jobos.email.imap.port:993}") private int port;
    @Value("${jobos.email.imap.username:}") private String username;
    @Value("${jobos.email.imap.password:}") private String password;
    @Value("${jobos.email.imap.protocol:imaps}") private String protocol;
    @Value("${jobos.email.imap.folder:INBOX}") private String folderName;

    @Scheduled(fixedDelayString = "${jobos.email.imap.poll-interval-ms:300000}")
    public void pollInbox() {
        if (host == null || host.isBlank() || username == null || username.isBlank() || password == null || password.isBlank()) return;
        Properties props = new Properties();
        props.put("mail.store.protocol", protocol);
        props.put("mail." + protocol + ".connectiontimeout", "10000");
        props.put("mail." + protocol + ".timeout", "15000");
        if ("imaps".equalsIgnoreCase(protocol)) props.put("mail.imaps.ssl.enable", "true");
        Store store = null;
        Folder folder = null;
        try {
            Session session = Session.getInstance(props);
            store = session.getStore(protocol);
            store.connect(host, port, username, password);
            folder = store.getFolder(folderName);
            folder.open(Folder.READ_WRITE);
            Message[] unread = folder.search(new FlagTerm(new Flags(Flags.Flag.SEEN), false));
            int from = Math.max(0, unread.length - 100);
            for (int i = from; i < unread.length; i++) {
                Message message = unread[i];
                try {
                    if (process(message)) message.setFlag(Flags.Flag.SEEN, true);
                } catch (Exception ex) { log.warn("Could not process inbox message: {}", safe(ex)); }
            }
        } catch (Exception ex) {
            log.warn("IMAP reply polling unavailable: {}", safe(ex));
        } finally {
            try { if (folder != null && folder.isOpen()) folder.close(false); } catch (Exception ignored) {}
            try { if (store != null && store.isConnected()) store.close(); } catch (Exception ignored) {}
        }
    }

    protected boolean process(Message message) throws Exception {
        String externalId = firstHeader(message, "Message-ID");
        if (externalId == null || externalId.isBlank()) return false;
        if (replyRepository.existsByExternalMessageId(externalId)) return true;
        List<String> references = new ArrayList<>();
        addIds(references, firstHeader(message, "In-Reply-To"));
        addIds(references, firstHeader(message, "References"));
        OutboundEmail outbound = null;
        for (String id : references) {
            outbound = outboundRepository.findFirstByMessageId(id).orElse(null);
            if (outbound != null) break;
        }
        String from = message.getFrom() == null || message.getFrom().length == 0 ? "unknown" : address(message.getFrom()[0]);
        String subject = Objects.toString(message.getSubject(), "");
        if (outbound == null) {
            String normalized = subject.replaceFirst("(?i)^(re|fw|fwd):\\s*", "").trim();
            List<OutboundEmail> candidates = outboundRepository.findByToEmailIgnoreCaseAndSubjectIgnoreCase(from, normalized);
            if (candidates.size() == 1) outbound = candidates.get(0);
        }
        if (outbound == null) return false;
        Instant received = message.getReceivedDate() == null ? Instant.now() : message.getReceivedDate().toInstant();
        RecruiterReply reply = replyRepository.save(RecruiterReply.builder().userId(outbound.getUserId())
                .outboundEmailId(outbound.getId()).applicationId(outbound.getApplicationId())
                .referralEmailId(outbound.getReferralEmailId()).externalMessageId(externalId)
                .fromEmail(from).subject(subject).body(extractText(message)).receivedAt(received).createdAt(Instant.now()).build());
        if (outbound.getReferralEmailId() != null) {
            referralRepository.findById(outbound.getReferralEmailId()).ifPresent(ref -> {
                ref.setStatus(ReferralEmail.Status.REPLIED);
                referralRepository.save(ref);
            });
        }
        if (outbound.getApplicationId() != null) {
            applicationService.logEvent(outbound.getApplicationId(), "RECRUITER_REPLY_RECEIVED", "AGENT:inbox-sync",
                    Map.of("replyId", reply.getId().toString(), "from", from, "subject", subject));
        }
        notificationService.create(outbound.getUserId(), "RECRUITER_REPLY_RECEIVED",
                "You received a recruiter/contact reply", from + " — " + subject,
                outbound.getApplicationId() == null ? "/contacts" : "/applications");
        return true;
    }

    private String extractText(Part part) throws Exception {
        Object content = part.getContent();
        if (content instanceof String text) return text.length() > 20000 ? text.substring(0, 20000) : text;
        if (content instanceof Multipart multipart) {
            StringBuilder htmlFallback = new StringBuilder();
            for (int i = 0; i < multipart.getCount(); i++) {
                BodyPart body = multipart.getBodyPart(i);
                if (Part.ATTACHMENT.equalsIgnoreCase(body.getDisposition())) continue;
                Object value = body.getContent();
                if (value instanceof String text && body.isMimeType("text/plain")) return text.substring(0, Math.min(20000, text.length()));
                if (value instanceof String text && body.isMimeType("text/html")) htmlFallback.append(text);
                if (value instanceof Multipart nested) htmlFallback.append(extractText(body));
            }
            String cleaned = htmlFallback.toString().replaceAll("(?s)<[^>]*>", " ").replaceAll("\\s+", " ").trim();
            return cleaned.substring(0, Math.min(20000, cleaned.length()));
        }
        return "";
    }
    private String firstHeader(Message m, String name) throws MessagingException { String[] values = m.getHeader(name); return values == null || values.length == 0 ? null : values[0]; }
    private void addIds(List<String> ids, String value) { if (value == null) return; Matcher m = Pattern.compile("<[^>]+>").matcher(value); while (m.find()) ids.add(m.group()); }
    private String address(Address address) { if (address instanceof jakarta.mail.internet.InternetAddress internet) return internet.getAddress(); return address.toString(); }
    private String safe(Exception e) { String m = e.getMessage(); return m == null ? e.getClass().getSimpleName() : m.substring(0, Math.min(240, m.length())); }
}
