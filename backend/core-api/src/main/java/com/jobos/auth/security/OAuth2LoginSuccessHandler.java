package com.jobos.auth.security;

import com.jobos.auth.entity.User;
import com.jobos.auth.repository.UserRepository;
import com.jobos.auth.service.EmailVerificationService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;

/**
 * On successful Google/GitHub login: find-or-create the local user record, then issue our
 * own JWT access token + refresh token cookie, exactly like the password login path — the
 * frontend never needs to know whether a session started via password or OAuth.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OAuth2LoginSuccessHandler extends SimpleUrlAuthenticationSuccessHandler {

    private final UserRepository userRepository;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;
    private final EmailVerificationService emailVerificationService;

    @Value("${jobos.cors.allowed-origins}")
    private String frontendUrl;

    @Value("${jobos.cookie.secure:false}")
    private boolean secureCookies;

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                                         Authentication authentication) throws IOException {

        OAuth2AuthenticationToken oauthToken = (OAuth2AuthenticationToken) authentication;
        OAuth2User oauth2User = oauthToken.getPrincipal();
        String provider = oauthToken.getAuthorizedClientRegistrationId(); // "google" | "github"

        String providerId;
        String email;
        String name;

        if ("google".equals(provider)) {
            providerId = oauth2User.getAttribute("sub");
            email = oauth2User.getAttribute("email");
            name = oauth2User.getAttribute("name");
        } else if ("github".equals(provider)) {
            Object githubId = oauth2User.getAttribute("id");
            providerId = githubId == null ? null : githubId.toString();
            email = oauth2User.getAttribute("email");
            name = oauth2User.getAttribute("name") != null
                    ? oauth2User.getAttribute("name")
                    : oauth2User.getAttribute("login");
        } else {
            redirectToLoginWithError(response, "unsupported_provider");
            return;
        }

        if (providerId == null || providerId.isBlank()) {
            redirectToLoginWithError(response, "verified_email_required");
            return;
        }

        User user = userRepository.findByOauthProviderAndOauthId(provider, providerId).orElse(null);
        // Existing linked GitHub users can still sign in if they later hide their email
        // from the public profile. First-time GitHub users need an email to verify.
        if (email == null || email.isBlank()) {
            if (user == null || user.getEmail() == null || user.getEmail().isBlank()) {
                redirectToLoginWithError(response, "verified_email_required");
                return;
            }
            email = user.getEmail();
        }
        email = email.trim().toLowerCase(java.util.Locale.ROOT);

        // Google explicitly supplies email_verified. GitHub's /user profile endpoint does
        // not provide an equivalent verified-email guarantee in this integration.
        boolean providerEmailVerified = "google".equals(provider)
                && Boolean.TRUE.equals(oauth2User.getAttribute("email_verified"));
        if ("google".equals(provider) && !providerEmailVerified) {
            redirectToLoginWithError(response, "verified_email_required");
            return;
        }

        boolean newlyCreated = false;

        if (user == null) {
            User existingByEmail = userRepository.findByEmailAndDeletedAtIsNull(email).orElse(null);
            if (existingByEmail != null) {
                // Only a verified Google identity may be linked to an existing password
                // account. Never silently replace a different OAuth identity.
                boolean hasDifferentOauthIdentity = existingByEmail.getOauthProvider() != null
                        && (!provider.equals(existingByEmail.getOauthProvider())
                        || !providerId.equals(existingByEmail.getOauthId()));
                if (!providerEmailVerified || hasDifferentOauthIdentity) {
                    redirectToLoginWithError(response, "account_exists");
                    return;
                }
                existingByEmail.setOauthProvider(provider);
                existingByEmail.setOauthId(providerId);
                existingByEmail.setEmailVerified(true);
                user = existingByEmail;
            } else {
                user = User.builder()
                        .email(email)
                        .fullName(name != null && !name.isBlank() ? name : email)
                        .oauthProvider(provider)
                        .oauthId(providerId)
                        .emailVerified(providerEmailVerified)
                        .role(User.Role.USER)
                        .createdAt(Instant.now())
                        .updatedAt(Instant.now())
                        .build();
                newlyCreated = true;
            }
        }

        user = userRepository.save(user);
        if (newlyCreated && !user.isEmailVerified()) {
            try {
                emailVerificationService.sendVerificationEmail(user.getId());
            } catch (Exception e) {
                // The user can request another verification email from account settings.
                // Do not lose an otherwise valid OAuth account because local SMTP is offline.
                log.warn("Could not send OAuth email verification for user {}: {}", user.getId(), e.getMessage());
            }
        }

        String accessToken = jwtService.generateAccessToken(user.getId(), user.getEmail(), user.getRole().name());
        String refreshToken = refreshTokenService.issue(user.getId());

        Cookie refreshCookie = buildRefreshCookie(refreshToken);
        response.addCookie(refreshCookie);

        // Redirect back to the SPA with the access token as a URL fragment (never a query param,
        // so it doesn't land in server logs) — frontend reads it once and stores it in memory.
        String redirectUrl = frontendOrigin() + "/oauth-callback#access_token=" + accessToken;
        response.sendRedirect(redirectUrl);
    }

    private void redirectToLoginWithError(HttpServletResponse response, String error) throws IOException {
        response.sendRedirect(frontendOrigin() + "/login?oauthError=" + error);
    }

    private String frontendOrigin() {
        return frontendUrl.split(",")[0].trim().replaceAll("/+$", "");
    }

    private Cookie buildRefreshCookie(String refreshToken) {
        Cookie cookie = new Cookie("refresh_token", refreshToken);
        cookie.setHttpOnly(true);
        cookie.setAttribute("SameSite", "Lax");
        cookie.setSecure(secureCookies);
        // Keep the same cookie path as password login so logout/account deletion clears it.
        cookie.setPath("/api/auth");
        cookie.setMaxAge(7 * 24 * 60 * 60);
        return cookie;
    }
}
