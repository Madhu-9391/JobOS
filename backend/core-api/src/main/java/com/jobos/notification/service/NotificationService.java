package com.jobos.notification.service;

import com.jobos.common.exception.AuthException;
import com.jobos.notification.entity.Notification;
import com.jobos.notification.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Every notification is persisted first, then pushed over WebSocket if the user happens to
 * be connected right now. That order matters: persistence is the source of truth (so a
 * notification sent while the user is offline is still there when they next open the app),
 * and the WebSocket push is purely a "by the way, right now" convenience on top.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final SimpMessagingTemplate messagingTemplate;

    @Transactional
    public Notification create(UUID userId, String type, String title, String body, String linkPath) {
        Notification notification = Notification.builder()
                .userId(userId)
                .type(type)
                .title(title)
                .body(body)
                .linkPath(linkPath)
                .isRead(false)
                .createdAt(Instant.now())
                .build();
        Notification savedNotification = notificationRepository.save(notification);

        Runnable realtimePush = () -> {
            try {
                messagingTemplate.convertAndSendToUser(
                        userId.toString(),
                        "/queue/notifications",
                        Map.of(
                                "id", savedNotification.getId().toString(),
                                "type", type,
                                "title", title,
                                "body", body != null ? body : "",
                                "linkPath", linkPath != null ? linkPath : "",
                                "createdAt", savedNotification.getCreatedAt().toString()
                        )
                );
            } catch (RuntimeException pushFailure) {
                // The database row is the source of truth. A socket push is best-effort and
                // must never roll back an already-created notification for offline users.
                log.warn("Notification {} persisted but real-time delivery failed ({})",
                        savedNotification.getId(), pushFailure.getClass().getSimpleName());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { realtimePush.run(); }
            });
        } else {
            // Fallback for direct/unit use outside a Spring transaction.
            realtimePush.run();
        }

        return savedNotification;
    }

    @Transactional(readOnly = true)
    public List<Notification> list(UUID userId) {
        return notificationRepository.findByUserIdOrderByCreatedAtDesc(userId);
    }

    @Transactional(readOnly = true)
    public long unreadCount(UUID userId) {
        return notificationRepository.countByUserIdAndIsReadFalse(userId);
    }

    @Transactional
    public void markRead(UUID userId, UUID notificationId) {
        Notification notification = notificationRepository.findByIdAndUserId(notificationId, userId)
                .orElseThrow(() -> new AuthException("NOTIFICATION_NOT_FOUND", "Notification not found"));
        notification.setRead(true);
        notificationRepository.save(notification);
    }

    @Transactional
    public void markAllRead(UUID userId) {
        notificationRepository.findByUserIdOrderByCreatedAtDesc(userId).stream()
                .filter(n -> !n.isRead())
                .forEach(n -> {
                    n.setRead(true);
                    notificationRepository.save(n);
                });
    }
}
