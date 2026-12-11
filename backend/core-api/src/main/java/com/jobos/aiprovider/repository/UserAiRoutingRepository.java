package com.jobos.aiprovider.repository;

import com.jobos.aiprovider.entity.UserAiRouting;
import com.jobos.common.ai.AiTaskType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserAiRoutingRepository extends JpaRepository<UserAiRouting, UUID> {

    List<UserAiRouting> findByUserId(UUID userId);

    Optional<UserAiRouting> findByUserIdAndTask(UUID userId, AiTaskType task);

    void deleteByUserId(UUID userId);
}
