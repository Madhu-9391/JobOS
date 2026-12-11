package com.jobos.careerintelligence.controller;

import com.jobos.careerintelligence.dto.CareerMemoryRequest;
import com.jobos.careerintelligence.dto.CareerOutcomeRequest;
import com.jobos.careerintelligence.service.CareerIntelligenceService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/career-os")
@RequiredArgsConstructor
public class CareerIntelligenceController {
    private final CareerIntelligenceService service;

    @GetMapping("/overview")
    public ResponseEntity<?> overview(Authentication auth) { return ResponseEntity.ok(service.overview(userId(auth))); }

    @PostMapping("/plans")
    public ResponseEntity<?> plan(Authentication auth, @RequestBody(required=false) Map<String,String> body) {
        return ResponseEntity.ok(service.createPlan(userId(auth), body == null ? null : body.get("goal")));
    }

    @GetMapping("/plans")
    public ResponseEntity<?> plans(Authentication auth) { return ResponseEntity.ok(service.runs(userId(auth))); }

    @GetMapping("/plans/{runId}")
    public ResponseEntity<?> plan(Authentication auth, @PathVariable UUID runId) { return ResponseEntity.ok(service.runDetails(userId(auth),runId)); }

    @GetMapping("/memory")
    public ResponseEntity<List<Map<String,Object>>> memories(Authentication auth) { return ResponseEntity.ok(service.memories(userId(auth))); }

    @PostMapping("/memory")
    public ResponseEntity<List<Map<String,Object>>> saveMemory(Authentication auth, @Valid @RequestBody CareerMemoryRequest request) {
        return ResponseEntity.ok(service.saveMemory(userId(auth),request.key(),request.category(),request.content()));
    }

    @DeleteMapping("/memory/{id}")
    public ResponseEntity<?> deleteMemory(Authentication auth, @PathVariable UUID id) { service.deleteMemory(userId(auth),id); return ResponseEntity.noContent().build(); }

    @PostMapping("/tasks/{taskId}/execute")
    public ResponseEntity<?> executeTask(Authentication auth, @PathVariable UUID taskId) {
        return ResponseEntity.ok(service.executeTask(userId(auth),taskId));
    }

    @PostMapping("/tasks/{taskId}/action")
    public ResponseEntity<?> taskAction(Authentication auth, @PathVariable UUID taskId, @RequestBody Map<String,String> body) {
        return ResponseEntity.ok(service.updateTask(userId(auth), taskId, body == null ? "" : body.getOrDefault("action", "")));
    }

    @PostMapping("/tasks/{taskId}/outcomes")
    public ResponseEntity<?> outcome(Authentication auth, @PathVariable UUID taskId, @Valid @RequestBody CareerOutcomeRequest request) {
        service.recordOutcome(userId(auth),taskId,request.outcome(),request.notes()); return ResponseEntity.accepted().build();
    }

    private UUID userId(Authentication auth) { return (UUID) auth.getPrincipal(); }
}
