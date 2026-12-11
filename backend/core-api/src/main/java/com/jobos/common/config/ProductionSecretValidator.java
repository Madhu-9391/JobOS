package com.jobos.common.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;

/** Fail closed when the production Compose overlay is enabled with sample/weak credentials. */
@Component
@ConditionalOnProperty(name = "jobos.production-mode", havingValue = "true")
public class ProductionSecretValidator {

    public ProductionSecretValidator(
            @Value("${spring.datasource.password}") String databasePassword,
            @Value("${spring.rabbitmq.password}") String rabbitPassword,
            @Value("${jobos.minio.secret-key}") String objectStoragePassword,
            @Value("${jobos.jwt.secret}") String jwtSecret,
            @Value("${jobos.security.encryption-key}") String encryptionKey,
            @Value("${AUTOMATION_API_TOKEN}") String automationToken,
            @Value("${GF_SECURITY_ADMIN_PASSWORD}") String grafanaPassword) {
        requireStrong("POSTGRES_PASSWORD", databasePassword, 24, "jobos_local_dev_pw");
        requireStrong("RABBITMQ_PASSWORD", rabbitPassword, 24, "jobos_local_dev_pw");
        requireStrong("MINIO_ROOT_PASSWORD", objectStoragePassword, 24, "jobos_local_dev_pw");
        requireStrong("JWT_SECRET", jwtSecret, 32,
                "jobos-local-jwt-secret-change-before-production-123456",
                "change_this_to_a_long_random_string_in_prod");
        requireStrong("JOBOS_ENCRYPTION_KEY", encryptionKey, 40,
                "am9ib3MtZGV2LWVuY3J5cHRpb24ta2V5LTAwMDAwMDA=",
                "change_this_to_a_base64_encoded_32_byte_key");
        requireStrong("AUTOMATION_API_TOKEN", automationToken, 32,
                "jobos-local-automation-token-change-before-production");
        requireStrong("GRAFANA_ADMIN_PASSWORD", grafanaPassword, 24, "admin");

        Set<String> unique = new HashSet<>();
        unique.addAll(java.util.List.of(databasePassword, rabbitPassword,
                objectStoragePassword, jwtSecret, encryptionKey, automationToken, grafanaPassword));
        if (unique.size() != 7) {
            throw new IllegalStateException("Production credentials must be distinct; do not reuse one secret across services.");
        }
    }

    private static void requireStrong(String name, String value, int minimumLength, String... forbidden) {
        if (value == null || value.length() < minimumLength) {
            throw new IllegalStateException(name + " must contain at least " + minimumLength + " characters in production.");
        }
        for (String sample : forbidden) {
            if (sample.equals(value)) {
                throw new IllegalStateException(name + " still uses a checked-in JobOS sample credential. Generate a unique secret before production startup.");
            }
        }
    }
}
