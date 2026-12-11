package com.jobos.common.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ProductionSecretValidatorTest {
    @Test
    void acceptsDistinctNonSampleProductionSecrets() {
        assertDoesNotThrow(() -> new ProductionSecretValidator(
                "db-secret-which-is-long-and-unique-01",
                "rabbit-secret-which-is-long-and-unique-02",
                "minio-secret-which-is-long-and-unique-03",
                "jwt-secret-which-is-long-and-unique-04-123456789",
                "YWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWE=",
                "automation-secret-which-is-long-and-unique-05",
                "grafana-secret-which-is-long-and-unique-06"));
    }

    @Test
    void rejectsKnownLocalDatabasePassword() {
        assertThrows(IllegalStateException.class, () -> new ProductionSecretValidator(
                "jobos_local_dev_pw", "rabbit-secret-which-is-long-and-unique-02",
                "minio-secret-which-is-long-and-unique-03", "jwt-secret-which-is-long-and-unique-04-123456789",
                "YWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWE=", "automation-secret-which-is-long-and-unique-05",
                "grafana-secret-which-is-long-and-unique-06"));
    }

    @Test
    void rejectsReusedSecretsAcrossServices() {
        String reused = "this-is-a-long-secret-but-must-not-be-reused";
        assertThrows(IllegalStateException.class, () -> new ProductionSecretValidator(
                reused, reused, "minio-secret-which-is-long-and-unique-03",
                "jwt-secret-which-is-long-and-unique-04-123456789",
                "YWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWE=", "automation-secret-which-is-long-and-unique-05",
                "grafana-secret-which-is-long-and-unique-06"));
    }
}
