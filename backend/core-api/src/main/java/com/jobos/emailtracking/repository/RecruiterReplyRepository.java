package com.jobos.emailtracking.repository;
import com.jobos.emailtracking.entity.RecruiterReply;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;
public interface RecruiterReplyRepository extends JpaRepository<RecruiterReply, UUID> {
 List<RecruiterReply> findByUserIdOrderByReceivedAtDesc(UUID userId);
 boolean existsByExternalMessageId(String externalMessageId);
}
