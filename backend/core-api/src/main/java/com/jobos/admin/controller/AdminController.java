package com.jobos.admin.controller;

import com.jobos.admin.dto.AdminUserResponse;
import com.jobos.admin.dto.SystemStatsResponse;
import com.jobos.admin.dto.UpdateUserRoleRequest;
import com.jobos.admin.service.AdminService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * Everything under /api/admin/** has required ROLE_ADMIN since Phase 3's SecurityConfig -
 * this controller is what that rule was written for. No method-level @PreAuthorize needed
 * on top of it; the path-matcher already covers every endpoint here the same way every other
 * controller in this app relies on path-based rules rather than per-method annotations.
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {

    private final AdminService adminService;

    @GetMapping("/stats")
    public ResponseEntity<SystemStatsResponse> stats() {
        return ResponseEntity.ok(adminService.getSystemStats());
    }

    @GetMapping("/users")
    public ResponseEntity<Page<AdminUserResponse>> listUsers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(defaultValue = "false") boolean includeDisabled
    ) {
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        return ResponseEntity.ok(adminService.listUsers(pageable, includeDisabled));
    }

    @PatchMapping("/users/{userId}/role")
    public ResponseEntity<AdminUserResponse> updateRole(
            Authentication authentication,
            @PathVariable UUID userId,
            @Valid @RequestBody UpdateUserRoleRequest request
    ) {
        UUID adminUserId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(adminService.updateUserRole(adminUserId, userId, request.role()));
    }

    @PostMapping("/users/{userId}/disable")
    public ResponseEntity<AdminUserResponse> disable(@PathVariable UUID userId) {
        return ResponseEntity.ok(adminService.disableUser(userId));
    }

    @PostMapping("/users/{userId}/enable")
    public ResponseEntity<AdminUserResponse> enable(@PathVariable UUID userId) {
        return ResponseEntity.ok(adminService.enableUser(userId));
    }
}
