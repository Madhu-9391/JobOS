package com.jobos.aiprovider.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

/**
 * One user's connection to one third-party AI provider. The API key exists only as
 * ciphertext in {@code encryptedApiKey}; it is excluded from toString so it can never reach a
 * log line, and it is never copied into any response DTO or the data export.
 */
@Entity
@Table(name = "user_ai_providers")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@ToString(exclude = "encryptedApiKey")
public class UserAiProvider {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "provider_type", nullable = false)
    private ProviderType providerType;

    @Column(name = "encrypted_api_key", nullable = false)
    private byte[] encryptedApiKey;

    @Column(name = "key_version", nullable = false)
    @Builder.Default
    private int keyVersion = 1;

    @Column(name = "key_last4", nullable = false, length = 4)
    private String keyLast4;

    @Column(name = "default_model")
    private String defaultModel;

    @Column(nullable = false)
    @Builder.Default
    private boolean enabled = true;

    @Column(name = "cloud_consent_at", nullable = false)
    private Instant cloudConsentAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "last_test_status")
    private TestStatus lastTestStatus;

    @Column(name = "last_tested_at")
    private Instant lastTestedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public enum TestStatus {
        OK, FAILED
    }
}
