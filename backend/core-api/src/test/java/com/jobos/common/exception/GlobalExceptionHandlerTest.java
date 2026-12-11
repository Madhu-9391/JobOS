package com.jobos.common.exception;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.jobos.common.dto.ErrorResponse;
import com.jobos.aiprovider.adapter.CloudProviderException;
import com.jobos.discovery.apify.ApifyException;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import java.lang.reflect.Proxy;
import java.net.SocketTimeoutException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class GlobalExceptionHandlerTest {

    private static final ListAppender<ILoggingEvent> LOGS = new ListAppender<>();

    static {
        LOGS.start();
        ((Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class)).addAppender(LOGS);
    }

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @BeforeEach
    void clearLogs() { LOGS.list.clear(); }

    private static HttpServletRequest request(String method, String uri) {
        return (HttpServletRequest) Proxy.newProxyInstance(GlobalExceptionHandlerTest.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, (proxy, m, args) -> switch (m.getName()) {
                    case "getRequestURI" -> uri;
                    case "getMethod" -> method;
                    default -> null;
                });
    }

    private long errorsLogged() {
        return LOGS.list.stream().filter(e -> e.getLevel() == Level.ERROR).count();
    }

    @Test
    void malformedJsonIsClientErrorAndDoesNotEchoOrLogSubmittedSecrets() {
        HttpMessageNotReadableException ex = new HttpMessageNotReadableException(
                "JSON parse error near \"apiKey\":\"sk-live-supersecret\"", (HttpInputMessage) null);
        ResponseEntity<ErrorResponse> response = handler.handleUnexpected(ex, request("POST", "/api/ai/providers"));
        assertEquals(400, response.getStatusCode().value());
        assertEquals("BAD_REQUEST", response.getBody().errorCode());
        assertFalse(response.getBody().message().contains("supersecret"));
        assertNotNull(response.getBody().correlationId());
        assertEquals(0, LOGS.list.size());
    }

    @Test
    void typeMismatchIsClientError() {
        ResponseEntity<ErrorResponse> response = handler.handleUnexpected(
                new TypeMismatchException("not-a-uuid", UUID.class), request("DELETE", "/api/ai/providers/not-a-uuid"));
        assertEquals(400, response.getStatusCode().value());
        assertEquals(0L, errorsLogged());
    }

    @Test
    void wrongHttpMethodKeepsFrameworkStatus() {
        ResponseEntity<ErrorResponse> response = handler.handleUnexpected(
                new HttpRequestMethodNotSupportedException("DELETE"), request("DELETE", "/api/ai/settings"));
        assertEquals(405, response.getStatusCode().value());
        assertEquals("METHOD_NOT_ALLOWED", response.getBody().errorCode());
        assertEquals(0L, errorsLogged());
    }


    @Test
    void duplicateRegistrationHasConflictStatusAndSpecificMessage() {
        ResponseEntity<ErrorResponse> response = handler.handleAuthException(
                new AuthException("EMAIL_ALREADY_REGISTERED", "An account with this email already exists"),
                request("POST", "/api/auth/register"));
        assertEquals(409, response.getStatusCode().value());
        assertEquals("EMAIL_ALREADY_REGISTERED", response.getBody().errorCode());
        assertTrue(response.getBody().message().contains("already exists"));
        assertNotNull(response.getBody().correlationId());
    }

    @Test
    void responseStatusExceptionPreservesActionableReason() {
        ResponseEntity<ErrorResponse> response = handler.handleUnexpected(
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Career plan not found"),
                request("GET", "/api/career-os/plans/1"));
        assertEquals(404, response.getStatusCode().value());
        assertEquals("Career plan not found", response.getBody().message());
    }

    @Test
    void databaseOutageIsReportedAsDependencyUnavailable() {
        ResponseEntity<ErrorResponse> response = handler.handleUnexpected(
                new IllegalStateException("wrapper", new DataAccessResourceFailureException("connection refused")),
                request("POST", "/api/auth/register"));
        assertEquals(503, response.getStatusCode().value());
        assertEquals("DATABASE_UNAVAILABLE", response.getBody().errorCode());
        assertTrue(response.getBody().message().contains("database"));
        assertEquals(0L, errorsLogged());
    }

    @Test
    void apifyTimeoutHasAnActionableMessage() {
        ResponseEntity<ErrorResponse> response = handler.handleUnexpected(
                new ApifyException(ApifyException.Kind.TIMEOUT, "internal timeout detail"),
                request("POST", "/api/discovery/run"));
        assertEquals(504, response.getStatusCode().value());
        assertEquals("APIFY_TIMEOUT", response.getBody().errorCode());
        assertTrue(response.getBody().message().contains("retry"));
    }

    @Test
    void localAiTimeoutIsReportedAsGatewayTimeout() {
        ResponseEntity<ErrorResponse> response = handler.handleUnexpected(
                new com.jobos.common.ai.AiProvider.AiProviderTimeoutException("Ollama timed out",
                        new SocketTimeoutException("Read timed out")),
                request("POST", "/api/resumes/master/upload"));
        assertEquals(504, response.getStatusCode().value());
        assertEquals("AI_PROVIDER_TIMEOUT", response.getBody().errorCode());
        assertTrue(response.getBody().message().contains("AI provider"));
        assertFalse(response.getBody().message().contains("Ollama timed out"));
    }

    @Test
    void cloudProviderUnreachableIsNotMisclassifiedAsGenericConnectedServiceFailure() {
        ResponseEntity<ErrorResponse> response = handler.handleUnexpected(
                new CloudProviderException(CloudProviderException.Kind.UNREACHABLE, "provider unavailable",
                        new org.springframework.web.client.ResourceAccessException("connection refused")),
                request("POST", "/api/resumes/master/upload"));
        assertEquals(502, response.getStatusCode().value());
        assertEquals("AI_PROVIDER_UNAVAILABLE", response.getBody().errorCode());
        assertTrue(response.getBody().message().contains("AI provider"));
    }

    @Test
    void localProviderConnectionFailureHasAnAiSpecificError() {
        ResponseEntity<ErrorResponse> response = handler.handleUnexpected(
                new com.jobos.common.ai.AiProvider.AiProviderException("Ollama request failed",
                        new org.springframework.web.client.ResourceAccessException("connection refused")),
                request("POST", "/api/resumes/master/upload"));
        assertEquals(502, response.getStatusCode().value());
        assertEquals("AI_PROVIDER_UNAVAILABLE", response.getBody().errorCode());
        assertTrue(response.getBody().message().contains("AI provider"));
    }

    @Test
    void unexpectedFailureIsLoggedAndReturnsCorrelationIdWithoutLeakingException() {
        ResponseEntity<ErrorResponse> response = handler.handleUnexpected(
                new IllegalStateException("db exploded with password=secret"), request("POST", "/api/x"));
        assertEquals(500, response.getStatusCode().value());
        assertEquals("INTERNAL_ERROR", response.getBody().errorCode());
        assertFalse(response.getBody().message().contains("secret"));
        assertNotNull(response.getBody().correlationId());
        assertEquals(1L, errorsLogged());
        ILoggingEvent logged = LOGS.list.get(0);
        assertTrue(logged.getFormattedMessage().contains(response.getBody().correlationId()));
        assertTrue(logged.getFormattedMessage().contains("method=POST"));
        assertTrue(logged.getFormattedMessage().contains("path=/api/x"));
        assertNotNull(logged.getThrowableProxy());
    }
}
