package com.jobos.discovery.controller;

import com.jobos.discovery.dto.ApifyStatusResponse;
import com.jobos.discovery.dto.ConnectApifyRequest;
import com.jobos.discovery.dto.CreateSourceRequest;
import com.jobos.discovery.dto.DiscoveryRunResponse;
import com.jobos.discovery.dto.SourceResponse;
import com.jobos.discovery.dto.UpdateSourceRequest;
import com.jobos.discovery.service.ApifyCredentialService;
import com.jobos.discovery.service.DiscoverySourceService;
import com.jobos.discovery.service.DiscoveryExecutionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * A user's own job discovery: their own Apify connection and their own sources. Authenticated by SecurityConfig's
 * default rule; the user always comes from the authenticated principal, never from the request. No response ever
 * contains a token.
 */
@RestController
@RequestMapping("/api/discovery")
@RequiredArgsConstructor
public class DiscoveryController {

    private final ApifyCredentialService credentialService;
    private final DiscoverySourceService sourceService;
    private final DiscoveryExecutionService executionService;

    @GetMapping("/title-suggestions")
    public ResponseEntity<List<String>> titleSuggestions(Authentication authentication, @RequestParam String title) {
        userId(authentication); // Require an authenticated JobOS session before exposing personalization workflow.
        return ResponseEntity.ok(com.jobos.discovery.service.JobTitleSuggestionService.suggest(title));
    }

    @GetMapping("/apify")
    public ResponseEntity<ApifyStatusResponse> apifyStatus(Authentication authentication) {
        return ResponseEntity.ok(credentialService.status(userId(authentication)));
    }

    @PutMapping("/apify")
    public ResponseEntity<ApifyStatusResponse> connectApify(Authentication authentication, @Valid @RequestBody ConnectApifyRequest request) {
        return ResponseEntity.ok(credentialService.connect(userId(authentication), request.token()));
    }

    @DeleteMapping("/apify")
    public ResponseEntity<Void> disconnectApify(Authentication authentication) {
        credentialService.disconnect(userId(authentication));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/actors/fallback")
    public com.jobos.discovery.apify.ApifyClient.FallbackBuild provisionFallback(Authentication authentication) {
        return credentialService.provisionFallback(userId(authentication));
    }

    @GetMapping("/actors/fallback/builds/{buildId}")
    public java.util.Map<String, String> fallbackBuild(Authentication authentication, @PathVariable String buildId) {
        return java.util.Map.of("status", credentialService.fallbackBuildStatus(userId(authentication), buildId));
    }

    @GetMapping("/actors/search")
    public ResponseEntity<List<com.jobos.discovery.apify.ApifyClient.ApifyActorStoreResult>> searchActors(
            Authentication authentication, @RequestParam String query,
            @RequestParam(defaultValue = "12") int limit) {
        return ResponseEntity.ok(credentialService.searchStore(userId(authentication), query, limit));
    }

    @GetMapping("/actors/inspect")
    public ResponseEntity<com.jobos.discovery.dto.ApifyActorInspectionResponse> inspectActor(
            Authentication authentication, @RequestParam String actorId) {
        var result = credentialService.inspectActor(userId(authentication), actorId);
        return ResponseEntity.ok(new com.jobos.discovery.dto.ApifyActorInspectionResponse(
                result.actorId(), result.title(), result.description(), result.deprecated(), result.buildNumber(),
                result.inputSchema(), result.exampleInput(), result.schemaAvailable()));
    }

    @GetMapping("/sources")
    public ResponseEntity<List<SourceResponse>> sources(Authentication authentication) {
        return ResponseEntity.ok(sourceService.list(userId(authentication)));
    }

    @PostMapping("/sources")
    public ResponseEntity<SourceResponse> createSource(Authentication authentication, @Valid @RequestBody CreateSourceRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(sourceService.create(userId(authentication), request));
    }

    @PatchMapping("/sources/{sourceId}")
    public ResponseEntity<SourceResponse> updateSource(Authentication authentication, @PathVariable UUID sourceId,
                                                       @Valid @RequestBody UpdateSourceRequest request) {
        return ResponseEntity.ok(sourceService.update(userId(authentication), sourceId, request));
    }

    @DeleteMapping("/sources/{sourceId}")
    public ResponseEntity<Void> deleteSource(Authentication authentication, @PathVariable UUID sourceId) {
        sourceService.delete(userId(authentication), sourceId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/sources/{sourceId}/preview")
    public ResponseEntity<DiscoveryRunResponse> previewSource(Authentication authentication, @PathVariable UUID sourceId) {
        return ResponseEntity.accepted().body(executionService.requestRun(userId(authentication), sourceId, true));
    }

    @PostMapping("/sources/{sourceId}/run")
    public ResponseEntity<DiscoveryRunResponse> runSource(Authentication authentication, @PathVariable UUID sourceId,
            @RequestParam(defaultValue = "false") boolean validateBeforeImport) {
        return ResponseEntity.accepted().body(executionService.requestRun(userId(authentication), sourceId, false, validateBeforeImport));
    }

    @GetMapping("/sources/{sourceId}/runs")
    public ResponseEntity<List<DiscoveryRunResponse>> sourceRuns(Authentication authentication, @PathVariable UUID sourceId) {
        return ResponseEntity.ok(executionService.recentRuns(userId(authentication), sourceId));
    }

    private static UUID userId(Authentication authentication) {
        return (UUID) authentication.getPrincipal();
    }
}
