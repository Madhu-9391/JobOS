package com.jobos.aiprovider.repository;

import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.aiprovider.entity.UserAiProvider;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserAiProviderRepository extends JpaRepository<UserAiProvider, UUID> {

    List<UserAiProvider> findByUserIdOrderByCreatedAtAsc(UUID userId);

    /** Always scope by owner - never load a provider by id alone. */
    Optional<UserAiProvider> findByIdAndUserId(UUID id, UUID userId);

    Optional<UserAiProvider> findByUserIdAndProviderType(UUID userId, ProviderType providerType);

    void deleteByUserId(UUID userId);
}
