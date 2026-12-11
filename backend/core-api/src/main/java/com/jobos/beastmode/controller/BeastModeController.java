package com.jobos.beastmode.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.auth.entity.User;
import com.jobos.auth.repository.UserRepository;
import com.jobos.beastmode.dto.BeastModeConfig;
import com.jobos.beastmode.dto.BeastModeRunResponse;
import com.jobos.beastmode.dto.BeastModeSettingsResponse;
import com.jobos.beastmode.entity.BeastModeRun;
import com.jobos.beastmode.repository.BeastModeRunRepository;
import com.jobos.beastmode.service.BeastModeStartService;
import com.jobos.common.exception.AuthException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/beast-mode")
@RequiredArgsConstructor
public class BeastModeController {

    private final UserRepository userRepository;
    private final BeastModeStartService startService;
    private final BeastModeRunRepository runRepository;
    private final ObjectMapper objectMapper;

    @GetMapping("/config")
    public ResponseEntity<BeastModeSettingsResponse> getConfig(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AuthException("USER_NOT_FOUND", "User not found"));
        var config = BeastModeConfig.fromStored(user.getBeastModeConfig());
        return ResponseEntity.ok(new BeastModeSettingsResponse(user.isBeastModeEnabled(),
                config.atsThreshold(), config.maxApplicationsPerDay()));
    }

    @PostMapping("/enable")
    public ResponseEntity<Void> enable(Authentication authentication, @Valid @RequestBody BeastModeConfig config) {
        UUID userId = (UUID) authentication.getPrincipal();
        User user = userRepository.findById(userId).orElseThrow(() -> new AuthException("USER_NOT_FOUND", "User not found"));
        user.setBeastModeEnabled(true);
        user.setBeastModeConfig(objectMapper.valueToTree(config));
        userRepository.save(user);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/disable")
    public ResponseEntity<Void> disable(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        User user = userRepository.findById(userId).orElseThrow(() -> new AuthException("USER_NOT_FOUND", "User not found"));
        user.setBeastModeEnabled(false);
        userRepository.save(user);
        return ResponseEntity.noContent().build();
    }

    /** Manually trigger a run right now, instead of waiting for the daily scheduled tick. */
    @PostMapping("/run")
    public ResponseEntity<BeastModeRunResponse> triggerRun(Authentication authentication,
            @Valid @RequestBody(required = false) BeastModeConfig runConfig) {
        UUID userId = (UUID) authentication.getPrincipal();
        BeastModeRun run = startService.start(userId, runConfig);
        return ResponseEntity.ok(toResponse(run));
    }

    @GetMapping("/runs")
    public ResponseEntity<List<BeastModeRunResponse>> runHistory(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        List<BeastModeRunResponse> response = runRepository.findByUserIdOrderByStartedAtDesc(userId)
                .stream().map(this::toResponse).toList();
        return ResponseEntity.ok(response);
    }

    private BeastModeRunResponse toResponse(BeastModeRun run) {
        return new BeastModeRunResponse(
                run.getId(), run.getStatus().name(), run.getJobsScanned(), run.getJobsQueuedForTailoring(),
                run.getApplicationsCreated(), run.getApplicationsSubmitted(), run.getReferralsDrafted(),
                run.getStartedAt(), run.getFinishedAt(),
                run.getErrors() == null ? objectMapper.createArrayNode() : run.getErrors()
        );
    }
}
