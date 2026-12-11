package com.jobos.auth.entity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "users")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@ToString(exclude = "passwordHash")
public class User {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(nullable = false, unique = true)
    private String email;

    /** Null if the user authenticates via OAuth only. */
    @Column(name = "password_hash")
    private String passwordHash;

    @Column(name = "oauth_provider")
    private String oauthProvider;

    @Column(name = "oauth_id")
    private String oauthId;

    @Column(name = "full_name", nullable = false)
    private String fullName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private Role role = Role.USER;

    @Column(name = "beast_mode_enabled", nullable = false)
    @Builder.Default
    private boolean beastModeEnabled = false;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "beast_mode_config", nullable = false, columnDefinition = "jsonb")
    @Builder.Default
    private JsonNode beastModeConfig = JsonNodeFactory.instance.objectNode();

    @Column(name = "email_verified", nullable = false)
    @Builder.Default
    private boolean emailVerified = false;

    // Master switch for sending anything to a third-party AI provider. Off by default: a new
    // user's AI work stays on the local model until they explicitly opt in.
    @Column(name = "ai_cloud_enabled", nullable = false)
    @Builder.Default
    private boolean aiCloudEnabled = false;

    // Profile fields the Application Copilot's automation service has always expected as
    // ResumeContext input (see automation/src/types.ts) but that never existed here until now.
    private String phone;

    @Column(name = "linkedin_url")
    private String linkedinUrl;

    @Column(name = "github_url")
    private String githubUrl;

    @Column(name = "portfolio_url")
    private String portfolioUrl;

    @Column(name = "work_authorization")
    private String workAuthorization;

    @Column(name = "notice_period_days")
    private Integer noticePeriodDays;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    public enum Role {
        USER, ADMIN
    }
}
