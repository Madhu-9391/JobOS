package com.jobos.emailtracking.repository;
import com.jobos.emailtracking.entity.OutboundEmail;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;
public interface OutboundEmailRepository extends JpaRepository<OutboundEmail, UUID> {
 Optional<OutboundEmail> findFirstByMessageId(String messageId);
 List<OutboundEmail> findByToEmailIgnoreCaseAndSubjectIgnoreCase(String toEmail, String subject);
}
