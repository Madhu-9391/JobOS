package com.jobos.discovery.repository;

import com.jobos.discovery.entity.DiscoverySource;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DiscoverySourceRepository extends JpaRepository<DiscoverySource, UUID> {

    List<DiscoverySource> findByUserIdOrderByCreatedAtAsc(UUID userId);

    List<DiscoverySource> findByEnabledTrue();

    @org.springframework.data.jpa.repository.Query("select s.id from DiscoverySource s where s.userId = :userId and s.enabled = true order by s.id")
    List<UUID> findEnabledIds(@org.springframework.data.repository.query.Param("userId") UUID userId);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select s from DiscoverySource s where s.id = :id and s.userId = :userId")
    Optional<DiscoverySource> lockOwnedSource(@org.springframework.data.repository.query.Param("id") UUID id,
            @org.springframework.data.repository.query.Param("userId") UUID userId);

    /** Every lookup of a single source goes through the owner: someone else's source simply isn't found. */
    Optional<DiscoverySource> findByIdAndUserId(UUID id, UUID userId);

    long countByUserId(UUID userId);

    long countByUserIdAndEnabledTrue(UUID userId);

    boolean existsByUserIdAndLabel(UUID userId, String label);

    void deleteByUserId(UUID userId);
}
