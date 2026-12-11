package com.jobos.auth.controller;

import com.jobos.auth.service.AuthService;
import com.jobos.auth.service.EmailVerificationService;
import com.jobos.auth.service.PasswordResetService;
import com.jobos.common.exception.AuthException;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuthControllerSecurityTest {
    private AuthController controller;
    private HttpServletRequest request;

    @BeforeEach
    void setUp() {
        controller = new AuthController(mock(AuthService.class), mock(PasswordResetService.class),
                mock(EmailVerificationService.class));
        ReflectionTestUtils.setField(controller, "allowedOrigins", "https://jobos.example,https://app.jobos.example");
        ReflectionTestUtils.setField(controller, "trustedProxies", "10.0.0.2");
        request = mock(HttpServletRequest.class);
    }

    @Test
    void ignoresForwardedForWhenSocketPeerIsNotTrusted() {
        when(request.getRemoteAddr()).thenReturn("198.51.100.10");
        when(request.getHeader("X-Forwarded-For")).thenReturn("203.0.113.99");
        assertEquals("198.51.100.10", ReflectionTestUtils.invokeMethod(controller, "extractClientIp", request));
    }

    @Test
    void usesRightmostForwardedAddressOnlyFromTrustedProxy() {
        when(request.getRemoteAddr()).thenReturn("10.0.0.2");
        when(request.getHeader("X-Forwarded-For")).thenReturn("203.0.113.99, 198.51.100.10");
        assertEquals("198.51.100.10", ReflectionTestUtils.invokeMethod(controller, "extractClientIp", request));
    }

    @Test
    void rejectsDisallowedRefreshOrigin() {
        when(request.getHeader("Origin")).thenReturn("https://attacker.example");
        assertThrows(AuthException.class, () -> ReflectionTestUtils.invokeMethod(controller,
                "requireAllowedBrowserOrigin", request));
    }

    @Test
    void acceptsConfiguredOrigin() {
        when(request.getHeader("Origin")).thenReturn("https://jobos.example");
        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(controller,
                "requireAllowedBrowserOrigin", request));
    }

    @Test
    void rejectsMissingOriginAndReferer() {
        assertThrows(AuthException.class, () -> ReflectionTestUtils.invokeMethod(controller,
                "requireAllowedBrowserOrigin", request));
    }
}
