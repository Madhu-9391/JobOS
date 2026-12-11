package com.jobos.notification.service;

import com.jobos.notification.dto.NotificationResponse;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NotificationReadServiceTest {
    @Test void mapsEveryFieldAndScopesListToRequestedUser() throws Exception {
        var jdbc=mock(JdbcTemplate.class);
        var user=UUID.randomUUID();
        var id=UUID.randomUUID();
        var time=OffsetDateTime.parse("2026-12-03T08:00:00Z");
        var rs=mock(ResultSet.class);
        when(rs.getObject("id",UUID.class)).thenReturn(id);
        when(rs.getString("type")).thenReturn("NEW_JOB_MATCH");
        when(rs.getString("title")).thenReturn("Fixture notification");
        when(rs.getString("body")).thenReturn("Fixture body");
        when(rs.getString("link_path")).thenReturn("/jobs");
        when(rs.getBoolean("is_read")).thenReturn(true);
        when(rs.getObject("created_at",OffsetDateTime.class)).thenReturn(time);
        when(jdbc.query(anyString(),org.mockito.ArgumentMatchers.<RowMapper<NotificationResponse>>any(),eq(user)))
            .thenAnswer(invocation -> {
                String sql=invocation.getArgument(0);
                assertTrue(sql.contains("WHERE user_id = ?"));
                assertTrue(sql.contains("ORDER BY created_at DESC"));
                RowMapper<NotificationResponse> mapper=invocation.getArgument(1);
                return List.of(mapper.mapRow(rs,0));
            });
        assertEquals(List.of(new NotificationResponse(id,"NEW_JOB_MATCH","Fixture notification",
            "Fixture body","/jobs",true,time.toInstant())),new NotificationReadService(jdbc).list(user));
    }

    @Test void countUsesUserAndUnreadPredicate() {
        var jdbc=mock(JdbcTemplate.class);
        var user=UUID.randomUUID();
        when(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE user_id=? AND is_read=false",
            Long.class,user)).thenReturn(50L);
        assertEquals(50L,new NotificationReadService(jdbc).unreadCount(user));
    }
}
