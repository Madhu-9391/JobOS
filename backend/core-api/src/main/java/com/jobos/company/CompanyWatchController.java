package com.jobos.company;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/company-watches")
@RequiredArgsConstructor
public class CompanyWatchController {
    private final CompanyWatchService service;

    public record Follow(@NotBlank @Size(max = 160) String company, @NotBlank @Size(max = 1000) String careerUrl,
                         @Size(max = 1000) String boardUrl, @Min(60) @Max(10080) int intervalMinutes) {}
    public record Settings(boolean enabled, @Min(60) @Max(10080) int intervalMinutes, @Size(max = 1000) String boardUrl) {}

    @GetMapping
    public List<CompanyWatchService.Watch> list(Authentication authentication) {
        return service.list((UUID) authentication.getPrincipal());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CompanyWatchService.Watch follow(Authentication authentication, @Valid @RequestBody Follow input) {
        return service.follow((UUID) authentication.getPrincipal(), input.company(), input.careerUrl(),
                input.boardUrl(), input.intervalMinutes());
    }

    @PatchMapping("/{id}")
    public CompanyWatchService.Watch configure(Authentication authentication, @PathVariable UUID id, @Valid @RequestBody Settings input) {
        return service.configure((UUID) authentication.getPrincipal(), id, input.enabled(), input.intervalMinutes(), input.boardUrl());
    }

    @PostMapping("/{id}/refresh")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void refresh(Authentication authentication, @PathVariable UUID id) {
        service.refresh((UUID) authentication.getPrincipal(), id);
    }
}
