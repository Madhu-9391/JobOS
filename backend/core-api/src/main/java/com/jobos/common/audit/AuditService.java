package com.jobos.common.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Records security-relevant events. Runs inside the caller's transaction, so an event and the
 * change it describes commit or roll back together. Callers must never put secrets (API keys,
 * passwords, tokens) in the metadata - describe WHAT changed, not the values.
 */
@Service
@RequiredArgsConstructor
public class AuditService {

    private final AuditLogRepository auditLogRepository;
    private final ObjectMapper objectMapper;

    public void record(UUID userId, String action, Map<String, ?> metadata) {
        JsonNode node = objectMapper.valueToTree(metadata == null ? Map.of() : metadata);
        auditLogRepository.save(AuditLog.builder()
                .userId(userId)
                .action(action)
                .metadata(node)
                .createdAt(Instant.now())
                .build());
    }
}
