package com.jobos.discovery.repository;

import com.jobos.discovery.entity.DiscoveryRun;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DiscoveryRunRepository extends JpaRepository<DiscoveryRun, UUID> {

    List<DiscoveryRun> findTop20BySourceIdAndUserIdOrderByCreatedAtDesc(UUID sourceId, UUID userId);

    Optional<DiscoveryRun> findByIdAndUserId(UUID id, UUID userId);

    long countByUserId(UUID userId);

    long countBySourceIdAndUserIdAndStatusIn(UUID sourceId, UUID userId, List<DiscoveryRun.Status> statuses);

    @Query(value = """
            SELECT id FROM discovery_runs
             WHERE next_action_at <= now() AND
                 (status IN ('REQUESTED', 'RUNNING', 'FETCHING')
                  OR (status = 'SUCCEEDED' AND scoring_status IN ('PENDING', 'RUNNING')))
             ORDER BY next_action_at, created_at, id
             LIMIT 32
            """, nativeQuery = true)
    List<UUID> findRunnableIds();

    @Query(value = "SELECT * FROM discovery_runs WHERE id = :id FOR UPDATE SKIP LOCKED", nativeQuery = true)
    Optional<DiscoveryRun> tryLock(@Param("id") UUID id);

    @Query(value = "SELECT * FROM discovery_runs WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<DiscoveryRun> lockForCheckpoint(@Param("id") UUID id);

    void deleteByUserId(UUID userId);
}
