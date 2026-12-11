package com.jobos.copilot.controller;

import com.jobos.copilot.dto.AutomationSessionResponse;
import com.jobos.copilot.dto.StartCopilotSessionRequest;
import com.jobos.copilot.dto.StartProfileResumeSyncRequest;
import com.jobos.copilot.service.ApplicationCopilotService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/copilot")
@RequiredArgsConstructor
public class ApplicationCopilotController {

    private final ApplicationCopilotService copilotService;

    @PostMapping("/session")
    public ResponseEntity<AutomationSessionResponse> startSession(
            Authentication authentication,
            @Valid @RequestBody StartCopilotSessionRequest request
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(copilotService.startSession(userId, request.jobId(), request.resumeId()));
    }

    @PostMapping("/profile-sync/session")
    public ResponseEntity<AutomationSessionResponse> startProfileResumeSync(
            Authentication authentication, @Valid @RequestBody StartProfileResumeSyncRequest request) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(copilotService.startProfileResumeSync(userId, request));
    }

    @GetMapping("/session/{sessionId}")
    public ResponseEntity<AutomationSessionResponse> getSession(Authentication authentication, @PathVariable String sessionId) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(copilotService.getSession(userId, sessionId));
    }

    @PostMapping("/session/{sessionId}/continue")
    public ResponseEntity<AutomationSessionResponse> continueSession(Authentication authentication, @PathVariable String sessionId) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(copilotService.continueSession(userId, sessionId));
    }

    @PostMapping("/session/{sessionId}/refill")
    public ResponseEntity<AutomationSessionResponse> refill(
            Authentication authentication,
            @PathVariable String sessionId,
            @RequestBody Map<String, String> body
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(copilotService.refillField(userId, sessionId, body.get("selector"), body.get("value")));
    }

    @PostMapping("/session/{sessionId}/interaction")
    public ResponseEntity<AutomationSessionResponse> interact(
            Authentication authentication, @PathVariable String sessionId, @RequestBody Map<String, Object> action) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(copilotService.interact(userId, sessionId, action));
    }

    @PostMapping("/session/{sessionId}/profile-resume-upload")
    public ResponseEntity<AutomationSessionResponse> uploadProfileResume(Authentication authentication, @PathVariable String sessionId) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(copilotService.uploadProfileResume(userId, sessionId));
    }

    /** Only reachable via an explicit user click in the frontend's review screen. */
    @PostMapping("/session/{sessionId}/submit")
    public ResponseEntity<AutomationSessionResponse> submit(Authentication authentication, @PathVariable String sessionId) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(copilotService.submit(userId, sessionId));
    }

    @PostMapping("/session/{sessionId}/confirm-submission")
    public ResponseEntity<Void> confirmSubmission(Authentication authentication, @PathVariable String sessionId) {
        UUID userId = (UUID) authentication.getPrincipal();
        copilotService.confirmSubmission(userId, sessionId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/session/{sessionId}/resolve-not-submitted")
    public ResponseEntity<Void> resolveNotSubmitted(Authentication authentication,@PathVariable String sessionId) {
        copilotService.resolveNotSubmitted((UUID)authentication.getPrincipal(),sessionId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/session/{sessionId}/discard")
    public ResponseEntity<Void> discard(Authentication authentication, @PathVariable String sessionId) {
        UUID userId = (UUID) authentication.getPrincipal();
        copilotService.discard(userId, sessionId);
        return ResponseEntity.noContent().build();
    }
}
