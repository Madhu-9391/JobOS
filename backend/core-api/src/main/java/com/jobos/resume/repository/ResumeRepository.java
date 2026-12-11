package com.jobos.resume.repository;

import com.jobos.resume.entity.Resume;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ResumeRepository extends JpaRepository<Resume, UUID> {

    Optional<Resume> findFirstByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(UUID userId, Resume.Type type);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<Resume> findTopByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(UUID userId, Resume.Type type);

    Optional<Resume> findByIdAndUserId(UUID id, UUID userId);

    Optional<Resume> findByIdAndUserIdAndJobIdAndType(UUID id, UUID userId, UUID jobId, Resume.Type type);

    List<Resume> findByUserIdAndTypeOrderByVersionDesc(UUID userId, Resume.Type type);

    List<Resume> findByParentResumeIdOrderByVersionDesc(UUID parentResumeId);

    long countByUserIdAndType(UUID userId, Resume.Type type);

    long countByType(Resume.Type type);
}
