package com.jobos.coach.repository;

import com.jobos.coach.entity.ChatMessage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.UUID;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, UUID> {

    List<ChatMessage> findByUserIdOrderByCreatedAtAsc(UUID userId);

    List<ChatMessage> findByUserIdOrderByCreatedAtDesc(UUID userId, Pageable pageable);
}
