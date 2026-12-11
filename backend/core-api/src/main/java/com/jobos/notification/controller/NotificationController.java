package com.jobos.notification.controller;

import com.jobos.notification.dto.NotificationResponse;
import com.jobos.notification.entity.Notification;
import com.jobos.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationController {
    @org.springframework.beans.factory.annotation.Value("${jobos.performance.coalesce-reads:false}")
    private boolean coalesceReads;
    @org.springframework.beans.factory.annotation.Value("${jobos.notifications.sql-read.enabled:false}")
    private boolean sqlRead;
    @org.springframework.beans.factory.annotation.Autowired
    private com.jobos.notification.service.NotificationReadService readService;
    private final com.jobos.common.performance.ReadCoalescer<UUID,ResponseEntity<List<NotificationResponse>>> notificationReads = new com.jobos.common.performance.ReadCoalescer<>();
    private final com.jobos.common.performance.ReadCoalescer<UUID,Map<String,Long>> unreadReads = new com.jobos.common.performance.ReadCoalescer<>();

    private final NotificationService notificationService;

    @GetMapping
    public ResponseEntity<List<NotificationResponse>> list(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return coalesceReads ? notificationReads.read(userId,() -> readNotifications(userId)) : readNotifications(userId);
    }
    private ResponseEntity<List<NotificationResponse>> readNotifications(UUID userId) {
        if (sqlRead) return ResponseEntity.ok(readService.list(userId));
        List<NotificationResponse> response = notificationService.list(userId).stream()
                .map(this::toResponse).toList();
        return ResponseEntity.ok(response);
    }

    @GetMapping("/unread-count")
    public ResponseEntity<Map<String, Long>> unreadCount(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(coalesceReads ? unreadReads.read(userId,() -> Map.of("count",readUnreadCount(userId))) : Map.of("count",readUnreadCount(userId)));
    }

    private long readUnreadCount(UUID userId) {
        return sqlRead ? readService.unreadCount(userId) : notificationService.unreadCount(userId);
    }

    @PostMapping("/{id}/read")
    public ResponseEntity<Void> markRead(Authentication authentication, @PathVariable UUID id) {
        UUID userId = (UUID) authentication.getPrincipal();
        notificationService.markRead(userId, id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/read-all")
    public ResponseEntity<Void> markAllRead(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        notificationService.markAllRead(userId);
        return ResponseEntity.noContent().build();
    }

    private NotificationResponse toResponse(Notification n) {
        return new NotificationResponse(n.getId(), n.getType(), n.getTitle(), n.getBody(),
                n.getLinkPath(), n.isRead(), n.getCreatedAt());
    }
}
