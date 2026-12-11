package com.jobos.emailtracking.controller;

import com.jobos.emailtracking.entity.RecruiterReply;
import com.jobos.emailtracking.repository.RecruiterReplyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/recruiter-replies")
@RequiredArgsConstructor
public class RecruiterReplyController {
    private final RecruiterReplyRepository repository;

    @GetMapping
    public ResponseEntity<List<RecruiterReply>> list(Authentication auth) {
        return ResponseEntity.ok(repository.findByUserIdOrderByReceivedAtDesc((UUID) auth.getPrincipal()));
    }
}
