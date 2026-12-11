package com.jobos.referral.repository;

import com.jobos.referral.entity.ReferralEmail;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReferralEmailRepository extends JpaRepository<ReferralEmail, UUID> {

    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    @Query(value = """
            UPDATE referral_emails SET status = 'SEND_UNCONFIRMED', subject = :subject, body = :body
             WHERE id = :id AND status IN ('DRAFT','FAILED')
               AND EXISTS (SELECT 1 FROM contacts c WHERE c.id = contact_id AND c.user_id = :userId)
            """, nativeQuery = true)
    int claimDelivery(@Param("id") UUID id, @Param("userId") UUID userId,
                      @Param("subject") String subject, @Param("body") String body);

    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true)
    @org.springframework.transaction.annotation.Transactional
    @Query("update ReferralEmail r set r.status = :status, r.sentAt = :sentAt, r.body = :body where r.id = :id and r.status = SEND_UNCONFIRMED")
    int finishDelivery(@Param("id") UUID id, @Param("status") ReferralEmail.Status status,
                       @Param("sentAt") java.time.Instant sentAt, @Param("body") String body);

    @Query(value = """
            SELECT re.* FROM referral_emails re
            JOIN contacts c ON c.id = re.contact_id
            WHERE re.application_id = :applicationId AND c.user_id = :userId
            ORDER BY re.created_at DESC
            """, nativeQuery = true)
    List<ReferralEmail> findByApplicationIdAndContact_UserIdOrderByCreatedAtDesc(
            @Param("applicationId") UUID applicationId, @Param("userId") UUID userId);

    Optional<ReferralEmail> findFirstByApplicationIdAndContactIdOrderByCreatedAtDesc(UUID applicationId, UUID contactId);

    Optional<ReferralEmail> findByTrackingPixelId(UUID trackingPixelId);

    List<ReferralEmail> findByContactIdOrderByCreatedAtDesc(UUID contactId);

    @Query(value = """
            SELECT count(*) FROM referral_emails re
            JOIN contacts c ON c.id = re.contact_id
            WHERE c.user_id = :userId
            """, nativeQuery = true)
    long countAllForUser(@Param("userId") UUID userId);

    @Query(value = """
            SELECT count(*) FROM referral_emails re
            JOIN contacts c ON c.id = re.contact_id
            WHERE c.user_id = :userId AND re.status IN ('SENT', 'DELIVERED', 'OPENED', 'REPLIED')
            """, nativeQuery = true)
    long countSentForUser(@Param("userId") UUID userId);

    @Query(value = """
            SELECT count(*) FROM referral_emails re
            JOIN contacts c ON c.id = re.contact_id
            WHERE c.user_id = :userId AND c.is_active = TRUE
              AND re.status IN ('OPENED','REPLIED')
            """, nativeQuery = true)
    long countOpenedForActiveContacts(@Param("userId") UUID userId);

    @Query(value = """
            SELECT count(*) FROM referral_emails re
            JOIN contacts c ON c.id = re.contact_id
            WHERE c.user_id = :userId AND c.is_active = TRUE
              AND re.created_at > :cutoff
            """, nativeQuery = true)
    long countRecentForActiveContacts(@Param("userId") UUID userId,
                                      @Param("cutoff") java.time.Instant cutoff);

    long countByStatusIn(List<ReferralEmail.Status> statuses);
}
