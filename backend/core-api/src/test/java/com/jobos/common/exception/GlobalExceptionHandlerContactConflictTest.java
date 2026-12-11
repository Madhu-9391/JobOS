package com.jobos.common.exception;

import com.jobos.common.dto.ErrorResponse;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GlobalExceptionHandlerContactConflictTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/contacts");

    @Test
    void expectedDuplicateContactExceptionMapsToConflict() {
        ResponseEntity<ErrorResponse> response = handler.handleAuthException(
                new AuthException("CONTACT_ALREADY_EXISTS", "An active contact already exists"), request);

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals("CONTACT_ALREADY_EXISTS", response.getBody().errorCode());
    }

    @Test
    void concurrentUniqueIndexViolationMapsToClearContactConflict() {
        DataIntegrityViolationException violation = new DataIntegrityViolationException(
                "duplicate key violates uq_contacts_active_user_email");

        ResponseEntity<ErrorResponse> response = handler.handleUnexpected(violation, request);

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals("CONTACT_ALREADY_EXISTS", response.getBody().errorCode());
        assertEquals("An active contact with this email already exists in your contacts.", response.getBody().message());
    }
}
