package com.jobos.notification.dto;

import java.time.Instant;
import java.util.UUID;

public record NotificationResponse(
        UUID id,
        String type,
        String title,
        String body,
        String linkPath,
        boolean isRead,
        Instant createdAt
) {
}
