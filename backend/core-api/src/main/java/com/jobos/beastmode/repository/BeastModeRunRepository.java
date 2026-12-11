package com.jobos.beastmode.repository;

import com.jobos.beastmode.entity.BeastModeRun;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BeastModeRunRepository extends JpaRepository<BeastModeRun, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from BeastModeRun r where r.id = :runId")
    Optional<BeastModeRun> findByIdForUpdate(@Param("runId") UUID runId);

    List<BeastModeRun> findByUserIdOrderByStartedAtDesc(UUID userId);

    Optional<BeastModeRun> findFirstByUserIdAndStatus(UUID userId, BeastModeRun.Status status);

    List<BeastModeRun> findByStatus(BeastModeRun.Status status);

    /** Runs started since the current UTC day boundary, used for a cross-run daily cap. */
    @Query("select r from BeastModeRun r where r.userId = :userId and coalesce(r.queuedAt, r.startedAt) >= :since")
    List<BeastModeRun> findQueuedSince(@Param("userId") UUID userId, @Param("since") Instant since);
}
