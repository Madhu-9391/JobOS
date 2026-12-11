package com.jobos.interviewprep.controller;

import com.jobos.interviewprep.dto.GenerateInterviewPrepRequest;
import com.jobos.interviewprep.dto.InterviewPrepResponse;
import com.jobos.interviewprep.entity.InterviewPrep;
import com.jobos.interviewprep.service.InterviewPrepService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/interview-prep")
@RequiredArgsConstructor
public class InterviewPrepController {

    private final InterviewPrepService interviewPrepService;

    @PostMapping("/generate")
    public ResponseEntity<InterviewPrepResponse> generate(
            Authentication authentication,
            @Valid @RequestBody GenerateInterviewPrepRequest request
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        InterviewPrep prep = interviewPrepService.requestGeneration(userId, request.jobId());
        return ResponseEntity.ok(toResponse(prep));
    }

    @GetMapping("/{id}")
    public ResponseEntity<InterviewPrepResponse> get(Authentication authentication, @PathVariable UUID id) {
        UUID userId = (UUID) authentication.getPrincipal();
        InterviewPrep prep = interviewPrepService.getOwned(userId, id);
        return ResponseEntity.ok(toResponse(prep));
    }

    private InterviewPrepResponse toResponse(InterviewPrep prep) {
        return new InterviewPrepResponse(
                prep.getId(), prep.getStatus().name(), prep.getQuestions(),
                prep.getError(), prep.getCreatedAt(), prep.getCompletedAt()
        );
    }
}
