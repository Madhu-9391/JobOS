package com.jobos.discovery.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

/**
 * A user's own Apify API token, encrypted. One per user, keyed by the user. There is no getter for a
 * plaintext token and no toString: the only way to the token is ApifyCredentialService.token(userId).
 */
@Entity
@Table(name = "apify_credentials")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ApifyCredential {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "encrypted_token", nullable = false)
    private byte[] encryptedToken;

    @Column(name = "key_version", nullable = false)
    private int keyVersion;

    @Column(name = "token_last4", nullable = false, length = 4)
    private String tokenLast4;

    @Column(name = "apify_username", length = 100)
    private String apifyUsername;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
