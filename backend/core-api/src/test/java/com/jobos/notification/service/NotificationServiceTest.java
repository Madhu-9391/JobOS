package com.jobos.notification.service;

import com.jobos.notification.entity.Notification;
import com.jobos.notification.repository.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class NotificationServiceTest {

    @Test
    void websocketFailureDoesNotDiscardPersistedNotification() {
        NotificationRepository repository = mock(NotificationRepository.class);
        SimpMessagingTemplate messaging = mock(SimpMessagingTemplate.class);
        when(repository.save(any(Notification.class))).thenAnswer(invocation -> {
            Notification notification = invocation.getArgument(0);
            notification.setId(UUID.randomUUID());
            return notification;
        });
        doThrow(new IllegalStateException("socket temporarily unavailable"))
                .when(messaging).convertAndSendToUser(anyString(), anyString(), any());
        NotificationService service = new NotificationService(repository, messaging);
        UUID userId = UUID.randomUUID();
        TransactionSynchronizationManager.initSynchronization();
        try {
            Notification result = assertDoesNotThrow(() -> service.create(userId, "JOB_MATCH", "New match",
                    "A matching job is available", "/jobs"));

            assertNotNull(result);
            assertEquals(userId, result.getUserId());
            assertFalse(result.isRead());
            verify(repository).save(any(Notification.class));
            verifyNoInteractions(messaging);

            for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
                assertDoesNotThrow(synchronization::afterCommit,
                        "real-time delivery failure must not fail the already-committed notification");
            }
            verify(messaging).convertAndSendToUser(eq(userId.toString()), eq("/queue/notifications"), any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
