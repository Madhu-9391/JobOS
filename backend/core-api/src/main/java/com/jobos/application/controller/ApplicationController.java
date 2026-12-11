package com.jobos.application.controller;

import com.jobos.application.dto.*;
import com.jobos.application.entity.Application;
import com.jobos.application.entity.ApplicationEvent;
import com.jobos.application.repository.ApplicationEventRepository;
import com.jobos.application.service.ApplicationService;
import com.jobos.common.email.EmailService;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/applications")
@RequiredArgsConstructor
public class ApplicationController {

    private final ApplicationService applicationService;
    private final com.jobos.application.service.ApplicationResponseCache applicationResponseCache;
    private final ApplicationEventRepository eventRepository;
    private final JobRepository jobRepository;
    private final EmailService emailService;
    private final com.jobos.emailtracking.service.OutboundEmailService outboundEmailService;

    @org.springframework.beans.factory.annotation.Autowired private com.jobos.application.service.PostApplicationWorkflow postApplicationWorkflow;
    @GetMapping("/{applicationId}/workflow")
    public ResponseEntity<com.jobos.application.service.PostApplicationWorkflow.WorkflowStatus> workflow(Authentication authentication,@PathVariable UUID applicationId){
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(postApplicationWorkflow.status((UUID)authentication.getPrincipal(),applicationId).orElse(null));
    }

    @PostMapping
    public ResponseEntity<ApplicationResponse> create(
            Authentication authentication,
            @Valid @RequestBody CreateApplicationRequest request
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        Application application = applicationService.create(userId, request.jobId(), request.resumeId());
        return ResponseEntity.ok(toResponse(userId, application));
    }

    @GetMapping(produces = org.springframework.http.MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<byte[]> list(
            Authentication authentication,
            @RequestParam(required = false) Application.Stage stage
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok().contentType(org.springframework.http.MediaType.APPLICATION_JSON).cacheControl(org.springframework.http.CacheControl.noStore()).body(applicationResponseCache.json(userId, stage));
    }

    @PatchMapping("/{applicationId}/stage")
    public ResponseEntity<ApplicationResponse> updateStage(
            Authentication authentication,
            @PathVariable UUID applicationId,
            @Valid @RequestBody UpdateStageRequest request
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        Application updated = applicationService.updateStage(
                userId, applicationId, request.stage(), request.note(), request.salaryOffered());
        return ResponseEntity.ok(toResponse(userId, updated));
    }

    @PatchMapping("/{applicationId}/followup-recipient")
    public ResponseEntity<ApplicationResponse> setFollowUpRecipient(Authentication authentication,
            @PathVariable UUID applicationId, @RequestBody Map<String, String> body) {
        UUID userId = (UUID) authentication.getPrincipal();
        String email = body.get("email");
        if (email != null && !email.isBlank() && !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"))
            throw new IllegalArgumentException("Invalid follow-up recipient email");
        return ResponseEntity.ok(toResponse(userId, applicationService.setFollowUpEmail(userId, applicationId, email)));
    }

    /** Full audit timeline for one application — every stage change, note, and follow-up event. */
    @GetMapping("/{applicationId}/timeline")
    public ResponseEntity<List<ApplicationEventResponse>> timeline(
            Authentication authentication,
            @PathVariable UUID applicationId
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        List<ApplicationEventResponse> response = applicationService.timeline(userId, applicationId)
                .stream()
                .map(this::toEventResponse)
                .toList();
        return ResponseEntity.ok(response);
    }

    /** Any follow-up drafts the scheduler has generated but the user hasn't sent or dismissed yet. */
    @GetMapping("/{applicationId}/followup-drafts")
    public ResponseEntity<List<ApplicationEventResponse>> followUpDrafts(
            Authentication authentication,
            @PathVariable UUID applicationId
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        applicationService.timeline(userId, applicationId); // validates ownership
        List<ApplicationEventResponse> drafts = eventRepository
                .findByApplicationIdAndEventTypeOrderByCreatedAtDesc(applicationId, "FOLLOWUP_DRAFT_READY")
                .stream()
                .map(this::toEventResponse)
                .toList();
        return ResponseEntity.ok(drafts);
    }

    /**
     * Sends a follow-up email — always a deliberate user action. The user reviews/edits the
     * AI-drafted subject/body and supplies the recipient before this fires; nothing here is
     * triggered automatically by the scheduler.
     */
    @PostMapping("/{applicationId}/followup/send")
    public ResponseEntity<Void> sendFollowUp(
            Authentication authentication,
            @PathVariable UUID applicationId,
            @Valid @RequestBody SendFollowUpRequest request
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        applicationService.timeline(userId, applicationId); // validates ownership

        outboundEmailService.sendAndTrack(userId, applicationId, null, "FOLLOWUP", request.toEmail(), request.subject(), request.body());
        applicationService.logEvent(applicationId, "FOLLOWUP_SENT", "USER",
                Map.of("toEmail", request.toEmail(), "subject", request.subject()));

        return ResponseEntity.noContent().build();
    }

    private ApplicationResponse toResponse(UUID userId, Application application) {
        return toResponse(application, jobRepository.findVisibleById(application.getJobId(), userId).orElse(null));
    }

    private ApplicationResponse toResponse(Application application, Job job) {
        return new ApplicationResponse(
                application.getId(),
                application.getJobId(),
                job != null ? job.getTitle() : "Unknown",
                job != null ? job.getCompany() : "Unknown",
                application.getResumeId(),
                application.getStage().name(),
                application.getSalaryOffered(),
                application.getNotes(),
                application.getAppliedAt(),
                application.getLastActivityAt(),
                application.getFollowupEmail()
        );
    }

    private ApplicationEventResponse toEventResponse(ApplicationEvent event) {
        return new ApplicationEventResponse(
                event.getId(),
                event.getEventType(),
                event.getActor(),
                event.getPayload(),
                event.getCreatedAt()
        );
    }
}
