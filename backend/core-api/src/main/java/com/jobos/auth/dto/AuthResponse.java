package com.jobos.auth.dto;

import java.util.UUID;

public record AuthResponse(
        String accessToken,
        long expiresInSeconds,
        UserSummary user
) {
    public record UserSummary(
            UUID id,
            String email,
            String fullName,
            String role,
            boolean emailVerified
    ) {
    }
}
