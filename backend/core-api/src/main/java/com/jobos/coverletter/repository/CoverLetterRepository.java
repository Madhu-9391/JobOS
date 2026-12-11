package com.jobos.coverletter.repository;

import com.jobos.coverletter.entity.CoverLetter;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CoverLetterRepository extends JpaRepository<CoverLetter, UUID> {

    Optional<CoverLetter> findByIdAndUserId(UUID id, UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CoverLetter c where c.id = :id")
    Optional<CoverLetter> findByIdForUpdate(@Param("id") UUID id);

    List<CoverLetter> findByUserIdOrderByCreatedAtDesc(UUID userId);

    long countByStatus(CoverLetter.Status status);

    Optional<CoverLetter> findFirstByApplicationIdOrderByCreatedAtDesc(UUID applicationId);
}
