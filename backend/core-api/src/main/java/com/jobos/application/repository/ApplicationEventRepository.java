package com.jobos.application.repository;

import com.jobos.application.entity.ApplicationEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.time.Instant;
import java.util.UUID;

public interface ApplicationEventRepository extends JpaRepository<ApplicationEvent, UUID> {

    boolean existsByApplicationIdAndEventType(UUID applicationId,String eventType);
    List<ApplicationEvent> findByApplicationIdOrderByCreatedAtDesc(UUID applicationId);

    List<ApplicationEvent> findByApplicationIdAndEventTypeOrderByCreatedAtDesc(UUID applicationId, String eventType);

    @Query(value = """
            SELECT count(*) FROM application_events ae
            JOIN applications a ON a.id = ae.application_id
            WHERE a.user_id = :userId AND ae.event_type = :eventType
            """, nativeQuery = true)
    long countByUserIdAndEventType(@Param("userId") UUID userId, @Param("eventType") String eventType);

    @Query(value = """
            SELECT count(DISTINCT ae.application_id)
              FROM application_events ae
              JOIN applications a ON a.id = ae.application_id
             WHERE a.user_id = :userId
               AND ae.event_type = 'APPLICATION_SUBMITTED'
               AND ae.actor = 'AGENT:copilot-auto'
               AND ae.created_at >= :since
            """, nativeQuery = true)
    long countAutomatedSubmissionsSince(@Param("userId") UUID userId, @Param("since") Instant since);
}
