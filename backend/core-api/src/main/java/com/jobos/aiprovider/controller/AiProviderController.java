package com.jobos.aiprovider.controller;

import com.jobos.aiprovider.dto.CloudSettingsResponse;
import com.jobos.aiprovider.dto.CreateProviderRequest;
import com.jobos.aiprovider.dto.ProviderResponse;
import com.jobos.aiprovider.dto.RoutingResponse;
import com.jobos.aiprovider.dto.SetPinRequest;
import com.jobos.aiprovider.dto.TestResultResponse;
import com.jobos.aiprovider.dto.UpdateCloudSettingsRequest;
import com.jobos.aiprovider.dto.UpdateProviderRequest;
import com.jobos.aiprovider.service.ProviderConnectionTester;
import com.jobos.aiprovider.service.UserAiProviderService;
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
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * A user's own AI providers. Authenticated by SecurityConfig's default rule. The user is ALWAYS
 * taken from the authenticated principal - never from the request - and every lookup in the
 * service is scoped to that user, so one user cannot see or touch another's keys. No response
 * ever contains a key, encrypted or not.
 */
@RestController
@RequestMapping("/api/ai")
@RequiredArgsConstructor
public class AiProviderController {

    private final UserAiProviderService providerService;
    private final ProviderConnectionTester connectionTester;
    private final com.jobos.aiprovider.catalog.ModelCatalog modelCatalog;

    @org.springframework.beans.factory.annotation.Autowired
    private com.jobos.aiprovider.service.LiveModelInventory inventory;

    @org.springframework.beans.factory.annotation.Autowired private com.jobos.common.ai.AiExecutionStatus executionStatus;
    @org.springframework.beans.factory.annotation.Autowired private com.jobos.common.ai.OllamaProvider ollama;
    @GetMapping("/execution-status")
    public ResponseEntity<java.util.List<com.jobos.common.ai.AiExecutionStatus.Status>> executionStatus(Authentication authentication){
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(executionStatus.list(userId(authentication)));
    }
    @GetMapping("/local-models")
    public ResponseEntity<java.util.Map<String,Object>> localModels(){
        return ResponseEntity.ok(java.util.Map.of("defaultModel",ollama.modelFor(com.jobos.common.ai.AiCapability.CHAT),"models",ollama.installedChatModels()));
    }

    @GetMapping("/models")
    public ResponseEntity<java.util.Map<com.jobos.aiprovider.entity.ProviderType, List<String>>> models(Authentication authentication) {
        if (inventory == null) return ResponseEntity.ok(modelCatalog.modelOptions());
        UUID user = userId(authentication);
        var result = new java.util.EnumMap<com.jobos.aiprovider.entity.ProviderType, List<String>>(com.jobos.aiprovider.entity.ProviderType.class);
        if (!providerService.isCloudEnabled(user)) return ResponseEntity.ok(result);
        for (var response : providerService.list(user)) {
            if (!response.enabled()) continue;
            try {
                var provider = providerService.getOwned(user, response.id());
                var found = inventory.get(provider, providerService.decryptApiKey(provider));
                result.put(provider.getProviderType(), found.models());
            } catch (RuntimeException ignored) {
                result.put(response.providerType(), List.of());
            }
        }
        return ResponseEntity.ok(result);
    }

    @GetMapping("/providers")
    public ResponseEntity<List<ProviderResponse>> list(Authentication authentication) {
        return ResponseEntity.ok(providerService.list(userId(authentication)));
    }

    @PostMapping("/providers")
    public ResponseEntity<ProviderResponse> create(Authentication authentication,
                                                   @Valid @RequestBody CreateProviderRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(providerService.create(userId(authentication), request));
    }

    @PatchMapping("/providers/{providerId}")
    public ResponseEntity<ProviderResponse> update(Authentication authentication, @PathVariable UUID providerId,
                                                   @Valid @RequestBody UpdateProviderRequest request) {
        return ResponseEntity.ok(providerService.update(userId(authentication), providerId, request));
    }

    @DeleteMapping("/providers/{providerId}")
    public ResponseEntity<Void> delete(Authentication authentication, @PathVariable UUID providerId) {
        providerService.delete(userId(authentication), providerId);
        return ResponseEntity.noContent().build();
    }

    /** Rate limited per user: it spends their tokens and probes a key. */
    @PostMapping("/providers/{providerId}/test")
    public ResponseEntity<TestResultResponse> test(Authentication authentication, @PathVariable UUID providerId) {
        return ResponseEntity.ok(connectionTester.test(userId(authentication), providerId));
    }

    @GetMapping("/settings")
    public ResponseEntity<CloudSettingsResponse> settings(Authentication authentication) {
        return ResponseEntity.ok(new CloudSettingsResponse(providerService.isCloudEnabled(userId(authentication))));
    }

    @PutMapping("/settings/cloud")
    public ResponseEntity<CloudSettingsResponse> setCloudEnabled(Authentication authentication,
                                                                 @Valid @RequestBody UpdateCloudSettingsRequest request) {
        UUID userId = userId(authentication);
        providerService.setCloudEnabled(userId, request.enabled());
        return ResponseEntity.ok(new CloudSettingsResponse(providerService.isCloudEnabled(userId)));
    }

    @GetMapping("/routing")
    public ResponseEntity<List<RoutingResponse>> routing(Authentication authentication) {
        return ResponseEntity.ok(providerService.listPins(userId(authentication)));
    }

    @PutMapping("/routing")
    public ResponseEntity<RoutingResponse> setPin(Authentication authentication, @Valid @RequestBody SetPinRequest request) {
        return ResponseEntity.ok(providerService.setPin(userId(authentication), request.task(), request.providerId(), request.modelId()));
    }

    private static UUID userId(Authentication authentication) {
        return (UUID) authentication.getPrincipal();
    }
}
