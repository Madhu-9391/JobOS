package com.jobos.account.controller;

import com.jobos.account.dto.DataExportResponse;
import com.jobos.account.dto.DeleteAccountRequest;
import com.jobos.account.dto.ProfileResponse;
import com.jobos.account.dto.UpdateProfileRequest;
import com.jobos.account.service.AccountService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/account")
@RequiredArgsConstructor
public class AccountController {

    private static final String REFRESH_COOKIE_NAME = "refresh_token";

    private final AccountService accountService;

    @org.springframework.beans.factory.annotation.Value("${jobos.cookie.secure:false}")
    private boolean secureCookies;

    @GetMapping("/profile")
    public ResponseEntity<ProfileResponse> getProfile(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(accountService.getProfile(userId));
    }

    @PatchMapping("/profile")
    public ResponseEntity<ProfileResponse> updateProfile(
            Authentication authentication,
            @Valid @RequestBody UpdateProfileRequest request
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(accountService.updateProfile(userId, request));
    }

    @PostMapping("/delete")
    public ResponseEntity<Void> deleteAccount(
            Authentication authentication,
            @RequestBody(required = false) DeleteAccountRequest request,
            HttpServletResponse response
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        String password = request != null ? request.password() : null;
        accountService.deleteAccount(userId, password);

        // Same cookie-clearing as logout - the account is gone, no session should survive it.
        Cookie cookie = new Cookie(REFRESH_COOKIE_NAME, "");
        cookie.setHttpOnly(true);
        cookie.setAttribute("SameSite", "Lax");
        cookie.setSecure(secureCookies); // match whatever the login/register flow used
        cookie.setPath("/api/auth");
        cookie.setMaxAge(0);
        response.addCookie(cookie);

        return ResponseEntity.noContent().build();
    }

    @GetMapping("/export")
    public ResponseEntity<DataExportResponse> exportData(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(accountService.exportData(userId));
    }
}
