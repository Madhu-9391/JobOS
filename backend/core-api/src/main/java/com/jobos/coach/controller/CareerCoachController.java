package com.jobos.coach.controller;

import com.jobos.coach.dto.ChatMessageResponse;
import com.jobos.coach.dto.ChatRequest;
import com.jobos.coach.dto.SkillGapResponse;
import com.jobos.coach.entity.ChatMessage;
import com.jobos.coach.service.CareerCoachService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/coach")
@RequiredArgsConstructor
public class CareerCoachController {

    private final CareerCoachService careerCoachService;

    @PostMapping("/chat")
    public ResponseEntity<ChatMessageResponse> chat(Authentication authentication, @Valid @RequestBody ChatRequest request) {
        UUID userId = (UUID) authentication.getPrincipal();
        ChatMessage reply = careerCoachService.chat(userId, request.message());
        return ResponseEntity.ok(toResponse(reply));
    }

    @GetMapping("/history")
    public ResponseEntity<List<ChatMessageResponse>> history(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        List<ChatMessageResponse> response = careerCoachService.history(userId).stream()
                .map(this::toResponse).toList();
        return ResponseEntity.ok(response);
    }

    @GetMapping("/skill-gaps")
    public ResponseEntity<SkillGapResponse> skillGaps(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(careerCoachService.skillGapAnalysis(userId));
    }

    private ChatMessageResponse toResponse(ChatMessage message) {
        return new ChatMessageResponse(
                message.getId(), message.getRole().name(), message.getContent(), message.getCreatedAt());
    }
}
