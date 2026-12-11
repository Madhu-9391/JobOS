package com.jobos.referral.repository;

import com.jobos.referral.entity.Contact;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface ContactRepository extends JpaRepository<Contact, UUID> {

    boolean existsByUserIdAndEmailIgnoreCase(UUID userId, String email);

    boolean existsByUserIdAndEmailIgnoreCaseAndActiveTrue(UUID userId, String email);

    java.util.Optional<Contact> findFirstByUserIdAndEmailIgnoreCase(UUID userId, String email);

    java.util.Optional<Contact> findFirstByUserIdAndEmailIgnoreCaseAndActiveTrue(UUID userId, String email);

    List<Contact> findByUserIdAndCompanyIgnoreCaseAndEmailVerifiedTrueAndActiveTrue(UUID userId, String company);

    List<Contact> findByUserIdOrderByCreatedAtDesc(UUID userId);

    List<Contact> findByUserIdAndActiveTrueOrderByCreatedAtDesc(UUID userId);

    java.util.Optional<Contact> findByIdAndUserIdAndActiveTrue(UUID id, UUID userId);

    @Query(value = """
            SELECT * FROM contacts
            WHERE user_id = :userId AND is_active = TRUE AND similarity(company, :company) > 0.3
            ORDER BY similarity(company, :company) DESC
            """, nativeQuery = true)
    List<Contact> findByUserIdAndCompanyFuzzy(@Param("userId") UUID userId, @Param("company") String company);
}
