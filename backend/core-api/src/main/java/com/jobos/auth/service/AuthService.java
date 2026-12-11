package com.jobos.auth.service;

import com.jobos.auth.dto.AuthResponse;
import com.jobos.auth.dto.LoginRequest;
import com.jobos.auth.dto.RegisterRequest;
import com.jobos.auth.entity.User;
import com.jobos.auth.repository.UserRepository;
import com.jobos.auth.security.JwtService;
import com.jobos.auth.security.RefreshTokenService;
import com.jobos.common.exception.AuthException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuthService {

    private static final int MAX_LOGIN_ATTEMPTS = 5;
    private static final Duration LOGIN_LOCKOUT_WINDOW = Duration.ofMinutes(15);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;
    private final StringRedisTemplate redisTemplate;
    private final EmailVerificationService emailVerificationService;

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        if (userRepository.existsByEmailAndDeletedAtIsNull(request.email())) {
            throw new AuthException("EMAIL_ALREADY_REGISTERED", "An account with this email already exists");
        }

        User user = User.builder()
                .email(request.email().toLowerCase().trim())
                .passwordHash(passwordEncoder.encode(request.password()))
                .fullName(request.fullName().trim())
                .role(User.Role.USER)
                .emailVerified(false)
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();

        user = userRepository.save(user);

        try {
            emailVerificationService.sendVerificationEmail(user.getId());
        } catch (Exception e) {
            // A verification email hiccup (SMTP down, etc.) should never block account
            // creation - the user can always hit "resend verification" once logged in.
            log.warn("Failed to send verification email for new user {}: {}", user.getId(), e.getMessage());
        }

        return buildAuthResponse(user);
    }

    @Transactional
    public AuthResponse login(LoginRequest request, String clientIp) {
        String lockoutKey = "login_attempts:" + request.email().toLowerCase().trim() + ":" + clientIp;

        Long attempts = redisTemplate.opsForValue().increment(lockoutKey);
        if (attempts != null && attempts == 1) {
            redisTemplate.expire(lockoutKey, LOGIN_LOCKOUT_WINDOW);
        }
        if (attempts != null && attempts > MAX_LOGIN_ATTEMPTS) {
            throw new AuthException("TOO_MANY_ATTEMPTS",
                    "Too many failed login attempts. Try again in a few minutes.");
        }

        User user = userRepository.findByEmailAndDeletedAtIsNull(request.email().toLowerCase().trim())
                .orElseThrow(() -> new AuthException("INVALID_CREDENTIALS", "Invalid email or password"));

        if (user.getPasswordHash() == null) {
            throw new AuthException("OAUTH_ONLY_ACCOUNT",
                    "This account uses Google/GitHub sign-in. Please continue with that provider.");
        }

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new AuthException("INVALID_CREDENTIALS", "Invalid email or password");
        }

        // Successful login: clear the attempt counter for this email+IP.
        redisTemplate.delete(lockoutKey);

        return buildAuthResponse(user);
    }

    @Transactional(readOnly = true)
    public AuthResponse refresh(String rawRefreshToken) {
        UUID userId = refreshTokenService.validateAndConsume(rawRefreshToken)
                .orElseThrow(() -> new AuthException("INVALID_REFRESH_TOKEN", "Refresh token is invalid or expired"));

        User user = userRepository.findById(userId)
                .filter(u -> u.getDeletedAt() == null)
                .orElseThrow(() -> new AuthException("USER_NOT_FOUND", "User no longer exists"));

        return buildAuthResponse(user);
    }

    @Transactional(readOnly = true)
    public AuthResponse.UserSummary getUserSummary(UUID userId) {
        User user = userRepository.findById(userId)
                .filter(u -> u.getDeletedAt() == null)
                .orElseThrow(() -> new AuthException("USER_NOT_FOUND", "User no longer exists"));
        return new AuthResponse.UserSummary(user.getId(), user.getEmail(), user.getFullName(), user.getRole().name(), user.isEmailVerified());
    }

    public void logout(UUID userId) {
        refreshTokenService.revokeAllForUser(userId);
    }

    private AuthResponse buildAuthResponse(User user) {
        String accessToken = jwtService.generateAccessToken(user.getId(), user.getEmail(), user.getRole().name());
        return new AuthResponse(
                accessToken,
                jwtService.getAccessTokenTtlSeconds(),
                new AuthResponse.UserSummary(user.getId(), user.getEmail(), user.getFullName(), user.getRole().name(), user.isEmailVerified())
        );
    }

    /** Issues a fresh refresh token; kept separate so the controller can set it as an httpOnly cookie. */
    public String issueRefreshToken(UUID userId) {
        return refreshTokenService.issue(userId);
    }
}
