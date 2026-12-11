package com.jobos.discovery.service;

import com.jobos.common.audit.AuditService;
import com.jobos.discovery.repository.ApifyCredentialRepository;
import com.jobos.discovery.repository.DiscoveryRunRepository;
import com.jobos.discovery.repository.DiscoverySourceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

/** A user's Apify token, sources and run history do not outlive their account (deleted or disabled). */
@Component
@RequiredArgsConstructor
@Slf4j
public class DiscoveryPurger {

    private final ApifyCredentialRepository credentialRepository;
    private final DiscoverySourceRepository sourceRepository;
    private final DiscoveryRunRepository runRepository;
    private final AuditService auditService;

    @Transactional
    public void purgeAllForUser(UUID userId) {
        boolean hadToken = credentialRepository.existsById(userId);
        long sources = sourceRepository.countByUserId(userId);
        if (!hadToken && sources == 0) {
            return;
        }
        runRepository.deleteByUserId(userId);       // runs point at sources
        sourceRepository.deleteByUserId(userId);
        if (hadToken) {
            credentialRepository.deleteById(userId);
        }
        auditService.record(userId, "DISCOVERY_DATA_PURGED", Map.of("sources", sources, "hadToken", hadToken));
        log.info("Purged discovery data for user {} ({} sources, token: {})", userId, sources, hadToken);
    }
}
