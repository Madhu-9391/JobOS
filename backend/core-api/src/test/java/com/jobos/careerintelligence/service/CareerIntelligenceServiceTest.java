package com.jobos.careerintelligence.service;

import com.jobos.common.ai.AiHub;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CareerIntelligenceServiceTest {

    @Test
    void manualStartUsesSeparateInProgressStateAndRefreshesRunStatus() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        CareerIntelligenceService service = new CareerIntelligenceService(jdbc, mock(AiHub.class));
        UUID taskId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        when(jdbc.queryForMap(anyString(), any(Object[].class))).thenReturn(Map.of(
                "id", taskId, "agent_type", "PROFILE_AGENT", "title", "Verify profile",
                "status", "IN_PROGRESS", "attempts", 0, "max_attempts", 3));

        Map<String, Object> result = service.updateTask(userId, taskId, "START");

        assertEquals("IN_PROGRESS", result.get("status"));
        org.mockito.ArgumentCaptor<String> sql = org.mockito.ArgumentCaptor.forClass(String.class);
        org.mockito.ArgumentCaptor<Object[]> args = org.mockito.ArgumentCaptor.forClass(Object[].class);
        verify(jdbc, times(2)).update(sql.capture(), args.capture());
        assertTrue(sql.getAllValues().get(0).contains("status IN (?,?)"));
        assertEquals("IN_PROGRESS", args.getAllValues().get(0)[0]);
        assertEquals("READY", args.getAllValues().get(0)[4]);
        assertEquals("BLOCKED", args.getAllValues().get(0)[5]);
        assertTrue(sql.getAllValues().get(1).contains("IN_PROGRESS"),
                "Run status aggregation must treat manual in-progress tasks as active");
    }

    @Test
    void manualStartCannotRestartTaskAlreadyInProgress() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        CareerIntelligenceService service = new CareerIntelligenceService(jdbc, mock(AiHub.class));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);

        assertThrows(ResponseStatusException.class,
                () -> service.updateTask(UUID.randomUUID(), UUID.randomUUID(), "START"));
        verify(jdbc, times(1)).update(anyString(), any(Object[].class));
        verify(jdbc, never()).queryForMap(anyString(), any(Object[].class));
    }
}
