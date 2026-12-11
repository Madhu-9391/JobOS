package com.jobos.admin.dto;

import java.time.Instant;
import java.util.UUID;

public record AdminUserResponse(
        UUID id,
        String email,
        String fullName,
        String role,
        boolean emailVerified,
        boolean beastModeEnabled,
        boolean oauthAccount,
        boolean disabled,
        Instant createdAt
) {
}
