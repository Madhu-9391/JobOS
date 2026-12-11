package com.jobos.resume.repository;

import com.jobos.resume.entity.UserLatexTemplate;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface UserLatexTemplateRepository extends JpaRepository<UserLatexTemplate, UUID> {
    Optional<UserLatexTemplate> findByUserId(UUID userId);
    void deleteByUserId(UUID userId);
}
