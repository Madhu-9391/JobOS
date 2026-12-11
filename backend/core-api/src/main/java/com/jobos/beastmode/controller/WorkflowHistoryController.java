package com.jobos.beastmode.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/beast-mode")
@RequiredArgsConstructor
public class WorkflowHistoryController {
    private final JdbcTemplate jdbc;
    public record WorkflowEvent(String id, UUID jobId, int attempt, String stage, Instant recordedAt) {}

    @GetMapping("/runs/{runId}/events")
    public ResponseEntity<List<WorkflowEvent>> events(Authentication authentication, @PathVariable UUID runId) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(jdbc.query("""
                SELECT id, job_id, attempt, stage, recorded_at FROM beast_workflow_events
                WHERE user_id = ? AND run_id = ? ORDER BY id DESC LIMIT 500
                """, (rs, row) -> new WorkflowEvent(rs.getString("id"), rs.getObject("job_id", UUID.class),
                rs.getInt("attempt"), rs.getString("stage"), rs.getTimestamp("recorded_at").toInstant()), userId, runId));
    }
}
