package com.jobos.beastmode.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface BeastModeOutboxRepository extends JpaRepository<BeastModeOutboxEvent, UUID> {

    /** SKIP LOCKED allows several API replicas to publish without claiming the same row. */
    @Query(value = "select * from beast_mode_outbox where published_at is null and dead_lettered_at is null and next_attempt_at <= :now order by created_at asc limit 5 for update skip locked", nativeQuery = true)
    List<BeastModeOutboxEvent> lockPendingForPublish(@Param("now") Instant now);
}
