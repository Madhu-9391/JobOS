package com.jobos.prediction.controller;

import com.jobos.prediction.dto.InterviewPredictionResponse;
import com.jobos.prediction.service.InterviewPredictionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/predictions")
@RequiredArgsConstructor
public class InterviewPredictionController {

    private final InterviewPredictionService predictionService;

    @GetMapping("/{jobId}")
    public ResponseEntity<InterviewPredictionResponse> predict(
            Authentication authentication,
            @PathVariable UUID jobId
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(predictionService.predict(userId, jobId));
    }
}
