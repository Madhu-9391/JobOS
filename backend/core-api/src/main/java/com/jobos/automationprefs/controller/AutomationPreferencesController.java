package com.jobos.automationprefs.controller;
import com.jobos.automationprefs.dto.*;
import com.jobos.automationprefs.service.AutomationPreferencesService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;
@RestController @RequestMapping("/api/automation-preferences") @RequiredArgsConstructor
public class AutomationPreferencesController {
    private final AutomationPreferencesService service;
    @GetMapping public ResponseEntity<AutomationPreferencesResponse> get(Authentication auth) {
        return ResponseEntity.ok(service.get((UUID) auth.getPrincipal()));
    }
    @PutMapping public ResponseEntity<AutomationPreferencesResponse> update(Authentication auth, @Valid @RequestBody AutomationPreferencesRequest body) {
        return ResponseEntity.ok(service.update((UUID) auth.getPrincipal(), body));
    }
}
