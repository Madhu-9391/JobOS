package com.jobos.auth.controller;

import com.jobos.auth.dto.AuthResponse;
import com.jobos.auth.dto.ForgotPasswordRequest;
import com.jobos.auth.dto.LoginRequest;
import com.jobos.auth.dto.RegisterRequest;
import com.jobos.auth.dto.ResetPasswordRequest;
import com.jobos.auth.service.AuthService;
import com.jobos.auth.service.EmailVerificationService;
import com.jobos.auth.service.PasswordResetService;
import com.jobos.common.exception.AuthException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;
import java.net.URI;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private static final String REFRESH_COOKIE_NAME = "refresh_token";
    private static final int REFRESH_COOKIE_MAX_AGE_SECONDS = 7 * 24 * 60 * 60;

    private final AuthService authService;
    private final PasswordResetService passwordResetService;
    private final EmailVerificationService emailVerificationService;

    @org.springframework.beans.factory.annotation.Value("${jobos.cookie.secure:false}")
    private boolean secureCookies;

    @org.springframework.beans.factory.annotation.Value("${jobos.cors.allowed-origins}")
    private String allowedOrigins;

    // Only trust forwarded client addresses from explicitly configured reverse-proxy peers.
    @org.springframework.beans.factory.annotation.Value("${jobos.security.trusted-proxies:}")
    private String trustedProxies;

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request,
                                                  HttpServletResponse response) {
        AuthResponse authResponse = authService.register(request);
        setRefreshCookie(response, authService.issueRefreshToken(authResponse.user().id()));
        return ResponseEntity.ok(authResponse);
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request,
                                               HttpServletRequest httpRequest,
                                               HttpServletResponse response) {
        String clientIp = extractClientIp(httpRequest);
        AuthResponse authResponse = authService.login(request, clientIp);
        setRefreshCookie(response, authService.issueRefreshToken(authResponse.user().id()));
        return ResponseEntity.ok(authResponse);
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(@CookieValue(name = REFRESH_COOKIE_NAME, required = false) String refreshToken,
                                                 HttpServletRequest request, HttpServletResponse response) {
        requireAllowedBrowserOrigin(request);
        if (refreshToken == null) {
            throw new AuthException("INVALID_REFRESH_TOKEN", "No refresh token present");
        }
        AuthResponse authResponse = authService.refresh(refreshToken);
        setRefreshCookie(response, authService.issueRefreshToken(authResponse.user().id()));
        return ResponseEntity.ok(authResponse);
    }

    @GetMapping("/me")
    public ResponseEntity<AuthResponse.UserSummary> me(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(authService.getUserSummary(userId));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(Authentication authentication, HttpServletRequest request, HttpServletResponse response) {
        requireAllowedBrowserOrigin(request);
        if (authentication != null) {
            UUID userId = (UUID) authentication.getPrincipal();
            authService.logout(userId);
        }
        clearRefreshCookie(response);
        return ResponseEntity.noContent().build();
    }

    /**
     * Always returns 204 regardless of whether the email exists, belongs to an OAuth-only
     * account, or is currently rate-limited — all of that is handled silently inside
     * PasswordResetService. Responding differently for "email not found" vs. "email sent"
     * is a classic account-enumeration leak (an attacker could otherwise use this endpoint to
     * discover which emails have accounts), so this endpoint deliberately can't distinguish
     * those cases from the outside no matter what actually happened.
     */
    @PostMapping("/forgot-password")
    public ResponseEntity<Void> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        passwordResetService.requestReset(request.email());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/reset-password")
    public ResponseEntity<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        passwordResetService.resetPassword(request.token(), request.newPassword());
        return ResponseEntity.noContent().build();
    }

    /** Public - the user clicks this from their email, they're not authenticated yet in that context. */
    @PostMapping("/verify-email")
    public ResponseEntity<Void> verifyEmail(@RequestParam("token") String token) {
        emailVerificationService.verifyEmail(token);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/resend-verification")
    public ResponseEntity<Void> resendVerification(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        emailVerificationService.sendVerificationEmail(userId);
        return ResponseEntity.noContent().build();
    }

    private void setRefreshCookie(HttpServletResponse response, String refreshToken) {
        Cookie cookie = new Cookie(REFRESH_COOKIE_NAME, refreshToken);
        cookie.setHttpOnly(true);
        cookie.setAttribute("SameSite", "Lax");
        // Defaults to false so local HTTP dev keeps working out of the box; set
        // JOBOS_COOKIE_SECURE=true (jobos.cookie.secure) once this is served over real HTTPS.
        // No more "flip this before deploying" comment to forget - it's just a setting now.
        cookie.setSecure(secureCookies);
        cookie.setPath("/api/auth");
        cookie.setMaxAge(REFRESH_COOKIE_MAX_AGE_SECONDS);
        response.addCookie(cookie);
    }

    private void clearRefreshCookie(HttpServletResponse response) {
        Cookie cookie = new Cookie(REFRESH_COOKIE_NAME, "");
        cookie.setHttpOnly(true);
        cookie.setAttribute("SameSite", "Lax");
        cookie.setSecure(secureCookies); // match whatever setRefreshCookie used, so clearing actually takes
        cookie.setPath("/api/auth");
        cookie.setMaxAge(0);
        response.addCookie(cookie);
    }

    private String extractClientIp(HttpServletRequest request) {
        String peer = request.getRemoteAddr();
        Set<String> trusted = Arrays.stream(trustedProxies.split(","))
                .map(String::trim).filter(value -> !value.isEmpty()).collect(Collectors.toSet());
        if (!trusted.contains(peer)) return peer;
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor == null || forwardedFor.isBlank()) return peer;
        // A trusted edge proxy must overwrite/append the observed client as the rightmost hop.
        String[] chain = forwardedFor.split(",");
        String candidate = chain[chain.length - 1].trim();
        return candidate.isEmpty() ? peer : candidate;
    }

    private void requireAllowedBrowserOrigin(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        if (origin == null || origin.isBlank()) {
            String referer = request.getHeader("Referer");
            if (referer != null && !referer.isBlank()) {
                try { origin = URI.create(referer).resolve("/").toString(); }
                catch (IllegalArgumentException ignored) { origin = null; }
                if (origin != null && origin.endsWith("/")) origin = origin.substring(0, origin.length() - 1);
            }
        }
        Set<String> allowed = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim).filter(value -> !value.isEmpty()).collect(Collectors.toSet());
        if (origin == null || !allowed.contains(origin)) {
            throw new AuthException("INVALID_REQUEST_ORIGIN", "This authentication request did not come from an allowed origin.");
        }
    }
}
