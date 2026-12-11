package com.jobos.common.exception;

import com.jobos.aiprovider.adapter.CloudProviderException;
import com.jobos.common.ai.AiProvider;
import com.jobos.common.dto.ErrorResponse;
import com.jobos.common.email.EmailService;
import com.jobos.common.storage.ObjectStorageService;
import com.jobos.discovery.apify.ApifyException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.amqp.AmqpException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mail.MailException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    @ExceptionHandler(AuthException.class)
    public ResponseEntity<ErrorResponse> handleAuthException(AuthException ex, HttpServletRequest request) {
        HttpStatus status = switch (ex.getErrorCode()) {
            case "INVALID_CREDENTIALS", "INVALID_REFRESH_TOKEN", "OAUTH_ONLY_ACCOUNT", "INVALID_BROWSER_AGENT_TOKEN" -> HttpStatus.UNAUTHORIZED;
            case "TOO_MANY_ATTEMPTS" -> HttpStatus.TOO_MANY_REQUESTS;
            case "EMAIL_ALREADY_REGISTERED", "APPLICATION_ALREADY_EXISTS", "CANNOT_DEMOTE_SELF",
                 "PROVIDER_ALREADY_EXISTS", "CONTACT_ALREADY_EXISTS", "SOURCE_LABEL_EXISTS", "SOURCE_ALREADY_RUNNING",
                 "REFERRAL_ALREADY_CLAIMED", "SOURCE_DISABLED", "TOO_MANY_SOURCES", "TOO_MANY_ENABLED_SOURCES", "BROWSER_AGENT_ALREADY_PAIRED", "BROWSER_AGENT_BUSY",
                 "AGENT_COMMAND_EXPIRED", "AUTO_SUBMISSION_REQUIRES_REVIEW", "SUBMISSION_REQUIRES_REVIEW", "APPLICATION_ALREADY_TRACKED" -> HttpStatus.CONFLICT;
            case "JOB_NOT_FOUND", "RESUME_NOT_FOUND", "USER_NOT_FOUND", "APPLICATION_NOT_FOUND",
                 "CONTACT_NOT_FOUND", "REFERRAL_NOT_FOUND", "COVER_LETTER_NOT_FOUND",
                 "NOTIFICATION_NOT_FOUND", "INTERVIEW_PREP_NOT_FOUND", "PROVIDER_NOT_FOUND",
                 "SOURCE_NOT_FOUND", "TAILORED_RESUME_NOT_FOUND", "COPILOT_SESSION_FORBIDDEN" -> HttpStatus.NOT_FOUND;
            case "APIFY_UNAVAILABLE" -> HttpStatus.BAD_GATEWAY;
            case "BROWSER_AGENT_OFFLINE", "BROWSER_AGENT_DISABLED" -> HttpStatus.SERVICE_UNAVAILABLE;
            case "BROWSER_AGENT_REQUEST_FAILED" -> HttpStatus.BAD_GATEWAY;
            case "COPILOT_SESSION_EXPIRED" -> HttpStatus.GONE;
            case "BROWSER_AGENT_OUTCOME_UNKNOWN" -> HttpStatus.GATEWAY_TIMEOUT;
            case "NO_MASTER_RESUME", "CONTACT_HAS_NO_EMAIL", "PORTAL_ACK_REQUIRED",
                 "SOURCE_PREVIEW_REQUIRED", "CLOUD_CONSENT_REQUIRED", "LOCAL_BROWSER_REQUIRED", "CURRENT_BROWSER_REQUIRED" -> HttpStatus.PRECONDITION_REQUIRED;
            default -> HttpStatus.BAD_REQUEST;
        };
        return respond(status, ex.getErrorCode(), ex.getMessage(), request);
    }

    @ExceptionHandler(com.jobos.resume.service.ResumeFileTextExtractionService.UnsupportedResumeFileException.class)
    public ResponseEntity<ErrorResponse> handleUnsupportedResumeFile(
            com.jobos.resume.service.ResumeFileTextExtractionService.UnsupportedResumeFileException ex,
            HttpServletRequest request) {
        return respond(HttpStatus.BAD_REQUEST, "UNSUPPORTED_RESUME_FILE", ex.getMessage(), request);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex,
                                                           HttpServletRequest request) {
        String correlationId = UUID.randomUUID().toString();
        List<ErrorResponse.FieldError> fieldErrors = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> new ErrorResponse.FieldError(fe.getField(),
                        fe.getDefaultMessage() == null ? "Invalid value" : fe.getDefaultMessage()))
                .toList();
        return ResponseEntity.badRequest().body(ErrorResponse.ofFieldErrors(
                request.getRequestURI(), fieldErrors, correlationId));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex, HttpServletRequest request) {
        String path = request.getRequestURI();

        // Client-side serialization/type errors must not be reported as server failures. Never echo
        // Jackson's exception text: it can contain submitted credentials or provider API keys.
        if (ex instanceof HttpMessageNotReadableException
                || ex instanceof org.springframework.beans.TypeMismatchException) {
            return respond(HttpStatus.BAD_REQUEST, "BAD_REQUEST",
                    "The request could not be understood. Check the format and values you sent.", request);
        }
        if (ex instanceof jakarta.validation.ConstraintViolationException violation) {
            List<ErrorResponse.FieldError> fields = violation.getConstraintViolations().stream()
                    .map(item -> new ErrorResponse.FieldError(
                            item.getPropertyPath().toString(), item.getMessage()))
                    .toList();
            return ResponseEntity.badRequest().body(ErrorResponse.ofFieldErrors(
                    request.getRequestURI(), fields, UUID.randomUUID().toString()));
        }
        if (ex instanceof BindException bindingException) {
            List<ErrorResponse.FieldError> fields = bindingException.getBindingResult().getFieldErrors().stream()
                    .map(item -> new ErrorResponse.FieldError(item.getField(),
                            item.getDefaultMessage() == null ? "Invalid value" : item.getDefaultMessage()))
                    .toList();
            return ResponseEntity.badRequest().body(ErrorResponse.ofFieldErrors(
                    request.getRequestURI(), fields, UUID.randomUUID().toString()));
        }

        if (ex instanceof ResponseStatusException statusException) {
            HttpStatusCode status = statusException.getStatusCode();
            String reason = safeReason(statusException.getReason(), status);
            return respond(status, codeFor(status), reason, request);
        }

        if (ex instanceof org.springframework.web.ErrorResponse frameworkError) {
            HttpStatusCode status = frameworkError.getStatusCode();
            String reason = safeReason(frameworkError.getBody().getDetail(), status);
            if (status.is5xxServerError()) {
                String correlationId = UUID.randomUUID().toString();
                log.error("Framework error correlationId={} method={} path={}", correlationId, request.getMethod(), path, ex);
                return ResponseEntity.status(status).body(ErrorResponse.of(codeFor(status),
                        "The service could not complete the request. Try again shortly.", path, correlationId));
            }
            return respond(status, codeFor(status), reason, request);
        }

        // Explicitly classify dependency failures. Classification walks the cause chain because
        // JDBC/Redis/mail clients are frequently wrapped by Spring or service-layer exceptions.
        Throwable cause = findCause(ex, DataIntegrityViolationException.class);
        if (cause != null) {
            if (containsCauseMessage(cause, "uq_contacts_active_user_email")) {
                return respond(HttpStatus.CONFLICT, "CONTACT_ALREADY_EXISTS",
                        "An active contact with this email already exists in your contacts.", request);
            }
            return respond(HttpStatus.CONFLICT, "RESOURCE_CONFLICT",
                    "This change conflicts with an existing record. Refresh the page and try again.", request);
        }
        if (findCause(ex, DataAccessResourceFailureException.class) != null
                || findCause(ex, org.springframework.jdbc.CannotGetJdbcConnectionException.class) != null
                || findCause(ex, org.hibernate.exception.JDBCConnectionException.class) != null) {
            return respond(HttpStatus.SERVICE_UNAVAILABLE, "DATABASE_UNAVAILABLE",
                    "The database is temporarily unavailable. Please try again shortly.", request);
        }
        if (findCause(ex, RedisConnectionFailureException.class) != null) {
            return respond(HttpStatus.SERVICE_UNAVAILABLE, "SESSION_SERVICE_UNAVAILABLE",
                    "The session service is temporarily unavailable. Please try again shortly.", request);
        }
        if (findCause(ex, MailException.class) != null || findCause(ex, EmailService.EmailSendException.class) != null) {
            return respond(HttpStatus.SERVICE_UNAVAILABLE, "EMAIL_SERVICE_UNAVAILABLE",
                    "Email delivery is temporarily unavailable. Try again later.", request);
        }
        CloudProviderException cloud = findCause(ex, CloudProviderException.class);
        if (cloud != null) {
            return handleCloudProvider(cloud, request);
        }
        if (findCause(ex, AiProvider.AiProviderTimeoutException.class) != null) {
            return respond(HttpStatus.GATEWAY_TIMEOUT, "AI_PROVIDER_TIMEOUT",
                    "The AI provider took too long to respond. Retry or configure a faster available model in Settings.", request);
        }
        AiProvider.AiProviderException aiProviderFailure = findCause(ex, AiProvider.AiProviderException.class);
        if (aiProviderFailure != null
                && findCause(aiProviderFailure, ResourceAccessException.class) != null) {
            return respond(HttpStatus.BAD_GATEWAY, "AI_PROVIDER_UNAVAILABLE",
                    "The configured AI provider could not be reached. Check its status and retry.", request);
        }
        if (findCause(ex, ObjectStorageService.ObjectStorageException.class) != null) {
            return respond(HttpStatus.SERVICE_UNAVAILABLE, "FILE_STORAGE_UNAVAILABLE",
                    "File storage is temporarily unavailable. Please try again shortly.", request);
        }
        if (findCause(ex, AmqpException.class) != null) {
            return respond(HttpStatus.SERVICE_UNAVAILABLE, "MESSAGE_BROKER_UNAVAILABLE",
                    "The background processing service is temporarily unavailable. Please retry shortly.", request);
        }
        if (findCause(ex, ResourceAccessException.class) != null) {
            return respond(HttpStatus.BAD_GATEWAY, "CONNECTED_SERVICE_UNAVAILABLE",
                    "A connected service could not be reached. Check its status and retry.", request);
        }
        if (findCause(ex, java.util.concurrent.TimeoutException.class) != null) {
            return respond(HttpStatus.GATEWAY_TIMEOUT, "REQUEST_TIMEOUT",
                    "A connected service took too long to respond. Please retry.", request);
        }

        ApifyException apify = findCause(ex, ApifyException.class);
        if (apify != null) {
            return handleApify(apify, request);
        }
        if (findCause(ex, AiProvider.AiProviderException.class) != null) {
            return respond(HttpStatus.BAD_GATEWAY, "AI_PROVIDER_ERROR",
                    "The AI provider could not complete this request. Check your provider connection and retry.", request);
        }

        // IllegalArgumentException is used in this codebase for user-supplied IDs, domains and
        // configuration values. Do not echo arbitrary messages because some include raw input.
        if (ex instanceof IllegalArgumentException) {
            return respond(HttpStatus.BAD_REQUEST, "INVALID_ARGUMENT",
                    "One or more values are invalid. Check your input and try again.", request);
        }

        String correlationId = UUID.randomUUID().toString();
        log.error("Unhandled exception correlationId={} method={} path={}",
                correlationId, request.getMethod(), path, ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ErrorResponse.of("INTERNAL_ERROR",
                        "The server encountered an unexpected error. Contact support with the reference ID if the problem continues.",
                        path, correlationId));
    }

    private ResponseEntity<ErrorResponse> handleApify(ApifyException ex, HttpServletRequest request) {
        return switch (ex.getKind()) {
            case AUTH -> respond(HttpStatus.UNAUTHORIZED, "APIFY_AUTH_FAILED",
                    "Apify rejected the configured token. Check the token in Settings.", request);
            case QUOTA -> respond(HttpStatus.TOO_MANY_REQUESTS, "APIFY_QUOTA_EXCEEDED",
                    "Apify usage limit reached. Check your Apify plan or retry later.", request);
            case NOT_FOUND -> respond(HttpStatus.NOT_FOUND, "APIFY_RESOURCE_NOT_FOUND",
                    "The requested Apify actor or run was not found. Check its ID and access.", request);
            case INVALID_REQUEST -> respond(HttpStatus.BAD_REQUEST, "APIFY_INVALID_REQUEST", ex.getMessage(), request);
            case TIMEOUT -> respond(HttpStatus.GATEWAY_TIMEOUT, "APIFY_TIMEOUT",
                    "Apify took too long to respond. Please retry.", request);
            case UNREACHABLE -> respond(HttpStatus.BAD_GATEWAY, "APIFY_UNAVAILABLE",
                    "Apify could not be reached. Check your connection and retry.", request);
            case PROVIDER_ERROR, BAD_RESPONSE -> respond(HttpStatus.BAD_GATEWAY, "APIFY_ERROR",
                    "Apify returned an unexpected response. Please retry later.", request);
        };
    }

    private ResponseEntity<ErrorResponse> handleCloudProvider(CloudProviderException ex, HttpServletRequest request) {
        return switch (ex.getKind()) {
            case AUTH -> respond(HttpStatus.UNAUTHORIZED, "AI_PROVIDER_AUTH_FAILED",
                    "The AI provider rejected its API key. Update the key in Settings.", request);
            case RATE_LIMIT -> respond(HttpStatus.TOO_MANY_REQUESTS, "AI_PROVIDER_RATE_LIMITED",
                    "The AI provider rate limit or quota was reached. Retry later or check your plan.", request);
            case MODEL_UNAVAILABLE -> respond(HttpStatus.BAD_REQUEST, "AI_MODEL_UNAVAILABLE",
                    "The selected model is unavailable for this provider. Choose another model.", request);
            case TIMEOUT -> respond(HttpStatus.GATEWAY_TIMEOUT, "AI_PROVIDER_TIMEOUT",
                    "The AI provider took too long to respond. Please retry.", request);
            case UNREACHABLE -> respond(HttpStatus.BAD_GATEWAY, "AI_PROVIDER_UNAVAILABLE",
                    "The AI provider could not be reached. Check its status and retry.", request);
            case TRUNCATED -> respond(HttpStatus.BAD_GATEWAY, "AI_RESPONSE_TRUNCATED",
                    "The AI response reached its output limit. Reduce the request and retry.", request);
            case INVALID_REQUEST -> respond(HttpStatus.BAD_REQUEST, "AI_PROVIDER_INVALID_REQUEST",
                    "The AI provider rejected the request. Check the model and input settings.", request);
            case PROVIDER_ERROR, BAD_RESPONSE -> respond(HttpStatus.BAD_GATEWAY, "AI_PROVIDER_ERROR",
                    "The AI provider returned an unusable response. Please retry later.", request);
        };
    }

    private ResponseEntity<ErrorResponse> respond(HttpStatusCode status, String code, String message,
                                                   HttpServletRequest request) {
        return ResponseEntity.status(status).body(ErrorResponse.of(code, message,
                request.getRequestURI(), UUID.randomUUID().toString()));
    }

    private String safeReason(String reason, HttpStatusCode status) {
        if (reason == null || reason.isBlank()) {
            HttpStatus known = HttpStatus.resolve(status.value());
            return known == null ? "The request could not be completed." : known.getReasonPhrase();
        }
        // ResponseStatusException reasons in this application are developer-authored, but cap the
        // size so a malformed exception cannot create an oversized response.
        return reason.length() > 240 ? reason.substring(0, 237) + "..." : reason;
    }

    private String codeFor(HttpStatusCode status) {
        return switch (status.value()) {
            case 400 -> "BAD_REQUEST";
            case 401 -> "UNAUTHORIZED";
            case 403 -> "FORBIDDEN";
            case 404 -> "NOT_FOUND";
            case 405 -> "METHOD_NOT_ALLOWED";
            case 409 -> "CONFLICT";
            case 413 -> "PAYLOAD_TOO_LARGE";
            case 415 -> "UNSUPPORTED_MEDIA_TYPE";
            case 429 -> "TOO_MANY_REQUESTS";
            case 502 -> "BAD_GATEWAY";
            case 503 -> "SERVICE_UNAVAILABLE";
            case 504 -> "GATEWAY_TIMEOUT";
            default -> status.is5xxServerError() ? "SERVER_ERROR" : "REQUEST_FAILED";
        };
    }

    private boolean containsCauseMessage(Throwable throwable, String expected) {
        Throwable current = throwable;
        int depth = 0;
        while (current != null && depth++ < 12) {
            if (current.getMessage() != null && current.getMessage().contains(expected)) return true;
            if (current.getCause() == current) break;
            current = current.getCause();
        }
        return false;
    }

    private <T extends Throwable> T findCause(Throwable error, Class<T> type) {
        Throwable current = error;
        int depth = 0;
        while (current != null && depth++ < 12) {
            if (type.isInstance(current)) return type.cast(current);
            if (current.getCause() == current) break;
            current = current.getCause();
        }
        return null;
    }
}
