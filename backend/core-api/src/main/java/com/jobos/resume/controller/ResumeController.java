package com.jobos.resume.controller;

import com.jobos.resume.dto.*;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeRepository;
import com.jobos.resume.service.ResumeDiffService;
import com.jobos.resume.service.ResumeExtractionService;
import com.jobos.resume.service.ResumeArtifactDownloadService;
import com.jobos.resume.service.ResumeFileTextExtractionService;
import com.jobos.resume.service.ResumeUploadProgressService;
import com.jobos.resume.service.ResumeTailoringService;
import com.jobos.resume.service.UserLatexTemplateService;
import com.jobos.resume.entity.UserLatexTemplate;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/resumes")
@RequiredArgsConstructor
public class ResumeController {

    private final ResumeExtractionService resumeExtractionService;
    private final ResumeRepository resumeRepository;
    private final ResumeTailoringService resumeTailoringService;
    private final ResumeDiffService resumeDiffService;
    private final ResumeFileTextExtractionService fileTextExtractionService;
    private final ResumeUploadProgressService uploadProgress;
    private final UserLatexTemplateService latexTemplateService;
    private final ResumeArtifactDownloadService artifactDownloadService;

    /** Accepts the master resume as pasted plain text. */
    @PostMapping("/master")
    public ResponseEntity<ResumeResponse> uploadMaster(
            Authentication authentication,
            @Valid @RequestBody UploadMasterResumeRequest request,
            @RequestHeader(value = "X-Resume-Upload-Id", required = false) UUID uploadId
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        if (uploadId != null) uploadProgress.begin(uploadId, userId, ResumeUploadProgressService.Stage.ANALYZING);
        try {
            Resume resume = resumeExtractionService.uploadMasterResume(userId, request.rawText(), uploadId);
            uploadProgress.update(uploadId, userId, ResumeUploadProgressService.Stage.COMPLETE);
            return ResponseEntity.ok(toResponse(resume));
        } catch (RuntimeException failure) {
            uploadProgress.update(uploadId, userId, ResumeUploadProgressService.Stage.FAILED);
            throw failure;
        }
    }

    /**
     * Accepts the master resume as an actual uploaded file (.pdf, .docx, or .txt) — real text
     * extraction via PDFBox/Apache POI, then the exact same extraction pipeline as the
     * paste-text endpoint above. This is what makes "upload your resume" and "paste your
     * resume" two doors into the same room rather than two different features.
     */
    @PostMapping(value = "/master/upload", consumes = "multipart/form-data")
    public ResponseEntity<ResumeResponse> uploadMasterFile(
            Authentication authentication,
            @RequestParam("file") MultipartFile file,
            @RequestHeader(value = "X-Resume-Upload-Id", required = false) UUID uploadId
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        if (uploadId != null) uploadProgress.begin(uploadId, userId, ResumeUploadProgressService.Stage.EXTRACTING_TEXT);
        try {
            String rawText = fileTextExtractionService.extractText(file);
            Resume resume = resumeExtractionService.uploadMasterResume(userId, rawText, uploadId);
            uploadProgress.update(uploadId, userId, ResumeUploadProgressService.Stage.COMPLETE);
            return ResponseEntity.ok(toResponse(resume));
        } catch (RuntimeException failure) {
            uploadProgress.update(uploadId, userId, ResumeUploadProgressService.Stage.FAILED);
            throw failure;
        }
    }

    @GetMapping("/master/upload-progress/{uploadId}")
    public ResponseEntity<ResumeUploadProgressResponse> getUploadProgress(
            Authentication authentication,
            @PathVariable UUID uploadId
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        return uploadProgress.getStage(uploadId, userId)
                .map(stage -> ResponseEntity.ok(new ResumeUploadProgressResponse(stage.name())))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @GetMapping("/master")
    public ResponseEntity<ResumeResponse> getActiveMaster(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return resumeRepository
                .findFirstByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(userId, Resume.Type.MASTER)
                .map(resume -> ResponseEntity.ok(toResponse(resume)))
                .orElse(ResponseEntity.noContent().build());
    }

    @PostMapping("/master/repair-skills")
    public ResponseEntity<ResumeResponse> repairMasterSkills(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return resumeExtractionService.getMasterWithSkillCoverage(userId)
                .map(resume -> ResponseEntity.ok(toResponse(resume)))
                .orElse(ResponseEntity.noContent().build());
    }

    /** Gets only metadata for the signed-in user's custom LaTeX template. */
    @GetMapping("/latex-template")
    public ResponseEntity<LatexTemplateResponse> getLatexTemplate(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        UserLatexTemplate template = latexTemplateService.get(userId);
        if (template == null) return ResponseEntity.noContent().build();
        return ResponseEntity.ok(toLatexTemplateResponse(template));
    }

    /** Stores a validated, private LaTeX template for this user. */
    @PostMapping(value = "/latex-template", consumes = "multipart/form-data")
    public ResponseEntity<LatexTemplateResponse> uploadLatexTemplate(
            Authentication authentication,
            @RequestParam("file") MultipartFile file
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(toLatexTemplateResponse(latexTemplateService.save(userId, file)));
    }

    @DeleteMapping("/latex-template")
    public ResponseEntity<Void> deleteLatexTemplate(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        latexTemplateService.delete(userId);
        return ResponseEntity.noContent().build();
    }

    private LatexTemplateResponse toLatexTemplateResponse(UserLatexTemplate template) {
        return new LatexTemplateResponse(template.getId(), template.getOriginalFilename(),
                template.getCreatedAt(), template.getUpdatedAt());
    }

    /** Module 2: generates a tailored resume (PDF + DOCX + LaTeX) for the given job, ATS >= 85 target. */
    @PostMapping("/tailor")
    public ResponseEntity<TailoredResumeResponse> tailor(
            Authentication authentication,
            @Valid @RequestBody TailorResumeRequest request
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        TailoredResumeResponse response = resumeTailoringService.tailorResumeForJob(userId, request.jobId());
        return ResponseEntity.ok(response);
    }

    /** Creates a short-lived, owner-checked download link for a previously generated artifact. */
    @GetMapping("/{resumeId}/download")
    public ResponseEntity<ResumeDownloadResponse> download(
            Authentication authentication,
            @PathVariable UUID resumeId,
            @RequestParam String format
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(artifactDownloadService.getDownload(userId, resumeId, format));
    }

    @GetMapping("/{resumeId}/content")
    public ResponseEntity<byte[]> downloadContent(
            Authentication authentication,
            @PathVariable UUID resumeId,
            @RequestParam String format
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        byte[] content = artifactDownloadService.getDownloadBytes(userId, resumeId, format);
        String contentType = format.equalsIgnoreCase("pdf")
                ? MediaType.APPLICATION_PDF_VALUE
                : "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(contentType)).body(content);
    }

    /** Diff view: master vs. tailored, plus keyword additions/removals and before/after ATS. */
    @GetMapping("/{resumeId}/diff")
    public ResponseEntity<ResumeDiffResponse> diff(Authentication authentication, @PathVariable UUID resumeId) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(resumeDiffService.computeDiff(userId, resumeId));
    }

    /** Version history for a tailored resume lineage (all versions generated for one job). */
    @GetMapping("/tailored/{jobId}/versions")
    public ResponseEntity<List<ResumeResponse>> versionHistory(Authentication authentication, @PathVariable UUID jobId) {
        UUID userId = (UUID) authentication.getPrincipal();
        List<ResumeResponse> versions = resumeRepository
                .findByUserIdAndTypeOrderByVersionDesc(userId, Resume.Type.TAILORED)
                .stream()
                .filter(r -> jobId.equals(r.getJobId()))
                .map(this::toResponse)
                .toList();
        return ResponseEntity.ok(versions);
    }

    /** Rollback: reactivate a previous tailored version for this job. */
    @PostMapping("/{resumeId}/rollback")
    public ResponseEntity<Void> rollback(Authentication authentication, @PathVariable UUID resumeId) {
        UUID userId = (UUID) authentication.getPrincipal();
        resumeTailoringService.rollbackToVersion(userId, resumeId);
        return ResponseEntity.noContent().build();
    }

    private ResumeResponse toResponse(Resume resume) {
        return new ResumeResponse(
                resume.getId(),
                resume.getType().name(),
                resume.getVersion(),
                resume.getExtractedJson(),
                resume.getCreatedAt(),
                resume.getAtsScore(),
                resume.isActive()
        );
    }
}
