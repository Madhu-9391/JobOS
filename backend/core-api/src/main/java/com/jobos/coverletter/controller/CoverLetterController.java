package com.jobos.coverletter.controller;

import com.jobos.common.storage.ObjectStorageService;
import com.jobos.coverletter.dto.CoverLetterResponse;
import com.jobos.coverletter.dto.GenerateCoverLetterRequest;
import com.jobos.coverletter.entity.CoverLetter;
import com.jobos.coverletter.service.CoverLetterService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/cover-letters")
@RequiredArgsConstructor
public class CoverLetterController {

    private final CoverLetterService coverLetterService;
    private final ObjectStorageService objectStorageService;

    @Value("${jobos.minio.cover-letter-bucket}")
    private String coverLetterBucket;

    /** Kicks off async generation - returns immediately with a PENDING record; poll GET /{id}. */
    @PostMapping("/generate")
    public ResponseEntity<CoverLetterResponse> generate(
            Authentication authentication,
            @Valid @RequestBody GenerateCoverLetterRequest request
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        CoverLetter coverLetter = coverLetterService.requestGeneration(userId, request.jobId(), request.applicationId());
        return ResponseEntity.ok(toResponse(coverLetter));
    }

    @GetMapping("/{id}")
    public ResponseEntity<CoverLetterResponse> get(Authentication authentication, @PathVariable UUID id) {
        UUID userId = (UUID) authentication.getPrincipal();
        CoverLetter coverLetter = coverLetterService.getOwned(userId, id);
        return ResponseEntity.ok(toResponse(coverLetter));
    }

    private CoverLetterResponse toResponse(CoverLetter coverLetter) {
        String pdfUrl = coverLetter.getPdfObjectKey() != null
                ? objectStorageService.presignedDownloadUrl(coverLetterBucket, coverLetter.getPdfObjectKey())
                : null;

        return new CoverLetterResponse(
                coverLetter.getId(),
                coverLetter.getStatus().name(),
                coverLetter.getContent(),
                pdfUrl,
                coverLetter.getError(),
                coverLetter.getCreatedAt(),
                coverLetter.getCompletedAt()
        );
    }
}
