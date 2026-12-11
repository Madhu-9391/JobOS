package com.jobos.notification.service;

import com.jobos.notification.dto.NotificationResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** Direct DTO projection; preserves the existing complete, user-scoped list. */
@Service
public class NotificationReadService {
    private final JdbcTemplate jdbc;
    public NotificationReadService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<NotificationResponse> list(UUID userId) {
        return jdbc.query("""
            SELECT id,type,title,body,link_path,is_read,created_at
            FROM notifications WHERE user_id = ?
            ORDER BY created_at DESC
            """, (r,i) -> new NotificationResponse(
                r.getObject("id", UUID.class),r.getString("type"),r.getString("title"),
                r.getString("body"),r.getString("link_path"),r.getBoolean("is_read"),
                r.getObject("created_at",OffsetDateTime.class).toInstant()), userId);
    }

    public long unreadCount(UUID userId) {
        return jdbc.queryForObject("SELECT count(*) FROM notifications WHERE user_id=? AND is_read=false",
                Long.class,userId);
    }
}
