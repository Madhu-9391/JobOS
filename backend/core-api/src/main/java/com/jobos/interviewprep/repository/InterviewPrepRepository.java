package com.jobos.interviewprep.repository;

import com.jobos.interviewprep.entity.InterviewPrep;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface InterviewPrepRepository extends JpaRepository<InterviewPrep, UUID> {

    Optional<InterviewPrep> findByIdAndUserId(UUID id, UUID userId);
}
