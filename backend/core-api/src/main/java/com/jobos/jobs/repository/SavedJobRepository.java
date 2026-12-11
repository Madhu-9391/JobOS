package com.jobos.jobs.repository;

import com.jobos.jobs.entity.SavedJob;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SavedJobRepository extends JpaRepository<SavedJob, UUID> {

    Optional<SavedJob> findByUserIdAndJobId(UUID userId, UUID jobId);

    List<SavedJob> findByUserIdAndJobIdIn(UUID userId, Collection<UUID> jobIds);

    void deleteByUserIdAndJobId(UUID userId, UUID jobId);
}
