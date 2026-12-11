package com.jobos.discovery.repository;

import com.jobos.discovery.entity.ApifyCredential;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface ApifyCredentialRepository extends JpaRepository<ApifyCredential, UUID> {
}
