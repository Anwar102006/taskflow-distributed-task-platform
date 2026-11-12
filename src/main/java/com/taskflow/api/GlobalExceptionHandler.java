package com.taskflow.api;

import com.taskflow.domain.exception.DomainValidationException;
import com.taskflow.domain.exception.InvalidStateTransitionException;
import com.taskflow.domain.exception.ResourceNotFoundException;
import com.taskflow.domain.exception.SelfRevocationNotAllowedException;
import jakarta.persistence.PersistenceException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.core.JacksonException;

import java.net.URI;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Global REST exception handler producing RFC 7807 Problem Details ({@code application/problem+json}).
 * Sanitizes persistence and deserialization errors so internal SQL, credentials, class names,
 * and stack traces are never exposed to API clients.
 */
@RestControllerAdvice
@ConditionalOnProperty(name = "taskflow.api.enabled", havingValue = "true", matchIfMissing = true)
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private static final URI VALIDATION_ERROR_TYPE = URI.create("urn:taskflow:problem:validation-error");
    private static final URI MALFORMED_REQUEST_TYPE = URI.create("urn:taskflow:problem:malformed-request");
    private static final URI DOMAIN_VALIDATION_TYPE = URI.create("urn:taskflow:problem:domain-validation-error");
    private static final URI INVALID_STATE_TYPE = URI.create("urn:taskflow:problem:invalid-state-transition");
    private static final URI RESOURCE_NOT_FOUND_TYPE = URI.create("urn:taskflow:problem:not-found");
    private static final URI SELF_REVOCATION_TYPE = URI.create("urn:taskflow:problem:self-revocation-not-allowed");
    private static final URI UNAUTHORIZED_TYPE = URI.create("urn:taskflow:problem:unauthorized");
    private static final URI FORBIDDEN_TYPE = URI.create("urn:taskflow:problem:forbidden");
    private static final URI PERSISTENCE_FAILURE_TYPE = URI.create("urn:taskflow:problem:persistence-failure");
    private static final URI PERSISTENCE_UNAVAILABLE_TYPE = URI.create("urn:taskflow:problem:persistence-unavailable");
    private static final URI INTERNAL_ERROR_TYPE = URI.create("urn:taskflow:problem:internal-error");

    public record FieldViolation(String field, String message) {
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        List<FieldViolation> violations = ex.getBindingResult()
                .getFieldErrors()
                .stream()
                .sorted(Comparator.comparing(FieldError::getField)
                        .thenComparing(fe -> Objects.toString(fe.getDefaultMessage(), "")))
                .map(fe -> new FieldViolation(
                        fe.getField(),
                        Objects.requireNonNullElse(fe.getDefaultMessage(), "Invalid value")))
                .toList();

        ProblemDetail problem = createProblem(
                HttpStatus.BAD_REQUEST,
                VALIDATION_ERROR_TYPE,
                "Validation Failed",
                "Request validation failed for one or more fields.",
                extractInstanceUri(request)
        );
        problem.setProperty("errors", violations);

        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .headers(headers)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        String fieldName = extractFieldNameFromCause(ex);
        String detail;
        List<FieldViolation> violations = null;

        if (fieldName != null) {
            String sanitizedMessage = sanitizedMessageForField(fieldName);
            detail = String.format("Request body contains an invalid value for field '%s'.", fieldName);
            violations = List.of(new FieldViolation(fieldName, sanitizedMessage));
        } else {
            detail = "Request body is missing, contains malformed JSON, or has an invalid root structure.";
        }

        ProblemDetail problem = createProblem(
                HttpStatus.BAD_REQUEST,
                MALFORMED_REQUEST_TYPE,
                "Malformed Request Body",
                detail,
                extractInstanceUri(request)
        );
        if (violations != null) {
            problem.setProperty("errors", violations);
        }

        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .headers(headers)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    @ExceptionHandler(DomainValidationException.class)
    public ResponseEntity<ProblemDetail> handleDomainValidation(
            DomainValidationException ex,
            HttpServletRequest request
    ) {
        ProblemDetail problem = createProblem(
                HttpStatus.BAD_REQUEST,
                DOMAIN_VALIDATION_TYPE,
                "Domain Validation Failed",
                ex.getMessage(),
                URI.create(request.getRequestURI())
        );
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    @ExceptionHandler(InvalidStateTransitionException.class)
    public ResponseEntity<ProblemDetail> handleInvalidStateTransition(
            InvalidStateTransitionException ex,
            HttpServletRequest request
    ) {
        ProblemDetail problem = createProblem(
                HttpStatus.CONFLICT,
                INVALID_STATE_TYPE,
                "Invalid State Transition",
                ex.getMessage(),
                URI.create(request.getRequestURI())
        );
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ProblemDetail> handleResourceNotFound(
            ResourceNotFoundException ex,
            HttpServletRequest request
    ) {
        ProblemDetail problem = createProblem(
                HttpStatus.NOT_FOUND,
                RESOURCE_NOT_FOUND_TYPE,
                "Resource Not Found",
                "Requested resource was not found.",
                URI.create(request.getRequestURI())
        );
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    @ExceptionHandler(SelfRevocationNotAllowedException.class)
    public ResponseEntity<ProblemDetail> handleSelfRevocation(
            SelfRevocationNotAllowedException ex,
            HttpServletRequest request
    ) {
        ProblemDetail problem = createProblem(
                HttpStatus.CONFLICT,
                SELF_REVOCATION_TYPE,
                "Self-Revocation Not Allowed",
                ex.getMessage(),
                URI.create(request.getRequestURI())
        );
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ProblemDetail> handleAuthenticationFailure(
            AuthenticationException ex,
            HttpServletRequest request
    ) {
        ProblemDetail problem = createProblem(
                HttpStatus.UNAUTHORIZED,
                UNAUTHORIZED_TYPE,
                "Unauthorized",
                "Authentication with a valid X-API-Key credential is required.",
                URI.create(request.getRequestURI())
        );
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleAccessDenied(
            AccessDeniedException ex,
            HttpServletRequest request
    ) {
        ProblemDetail problem = createProblem(
                HttpStatus.FORBIDDEN,
                FORBIDDEN_TYPE,
                "Forbidden",
                "You do not have permission to perform this operation.",
                URI.create(request.getRequestURI())
        );
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ProblemDetail> handleMethodArgumentTypeMismatch(
            MethodArgumentTypeMismatchException ex,
            HttpServletRequest request
    ) {
        ProblemDetail problem = createProblem(
                HttpStatus.BAD_REQUEST,
                VALIDATION_ERROR_TYPE,
                "Invalid Request Parameter",
                String.format("Parameter '%s' has an invalid format.", ex.getName()),
                URI.create(request.getRequestURI())
        );
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    @ExceptionHandler({TransientDataAccessException.class, DataAccessResourceFailureException.class})
    public ResponseEntity<ProblemDetail> handleTransientPersistenceFailure(
            DataAccessException ex,
            HttpServletRequest request
    ) {
        log.error("Database connectivity or transient persistence failure during request {}",
                request.getRequestURI(), ex);
        ProblemDetail problem = createProblem(
                HttpStatus.SERVICE_UNAVAILABLE,
                PERSISTENCE_UNAVAILABLE_TYPE,
                "Database Unavailable",
                "Unable to persist task due to a temporary database failure. Please retry later.",
                URI.create(request.getRequestURI())
        );
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    @ExceptionHandler({DataAccessException.class, PersistenceException.class})
    public ResponseEntity<ProblemDetail> handlePersistenceFailure(
            Exception ex,
            HttpServletRequest request
    ) {
        log.error("Persistence failure during request {}", request.getRequestURI(), ex);
        ProblemDetail problem = createProblem(
                HttpStatus.INTERNAL_SERVER_ERROR,
                PERSISTENCE_FAILURE_TYPE,
                "Persistence Failure",
                "An error occurred while persisting the task.",
                URI.create(request.getRequestURI())
        );
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpectedError(
            Exception ex,
            HttpServletRequest request
    ) {
        log.error("Unexpected error processing request {}", request.getRequestURI(), ex);
        ProblemDetail problem = createProblem(
                HttpStatus.INTERNAL_SERVER_ERROR,
                INTERNAL_ERROR_TYPE,
                "Internal Server Error",
                "An unexpected internal error occurred.",
                URI.create(request.getRequestURI())
        );
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    private ProblemDetail createProblem(
            HttpStatus status,
            URI type,
            String title,
            String detail,
            URI instance
    ) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(type);
        problem.setTitle(title);
        if (instance != null) {
            problem.setInstance(instance);
        }
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }

    private URI extractInstanceUri(WebRequest request) {
        if (request instanceof ServletWebRequest servletRequest) {
            return URI.create(servletRequest.getRequest().getRequestURI());
        }
        return null;
    }

    private String extractFieldNameFromCause(Throwable ex) {
        Throwable current = ex.getCause();
        while (current != null) {
            if (current instanceof JacksonException jacksonEx) {
                List<JacksonException.Reference> path = jacksonEx.getPath();
                if (path != null && !path.isEmpty()) {
                    for (int i = path.size() - 1; i >= 0; i--) {
                        String propertyName = path.get(i).getPropertyName();
                        if (propertyName != null && !propertyName.isBlank()) {
                            return propertyName;
                        }
                    }
                }
            }
            current = current.getCause();
        }
        return null;
    }

    private String sanitizedMessageForField(String fieldName) {
        return switch (fieldName) {
            case "taskType" -> "taskType is required and must be a nonblank string (max 64 characters)";
            case "priority" -> "priority must be one of: LOW, NORMAL, HIGH, CRITICAL";
            case "payload" -> "payload is required and must be a JSON object";
            case "scheduledAt" -> "scheduledAt must be a valid ISO-8601 timestamp with timezone offset";
            case "timeoutSeconds" -> "timeoutSeconds must be a valid positive integer";
            case "maxRetries" -> "maxRetries must be a valid non-negative integer";
            case "clientName" -> "clientName is required and must be a nonblank string (max 128 characters)";
            case "roles" -> "roles must be a non-empty array of valid role names (ROLE_CLIENT or ROLE_OPERATOR)";
            case "expiresAt" -> "expiresAt must be a valid ISO-8601 timestamp with timezone offset";
            default -> String.format("Field '%s' has an invalid value format", fieldName);
        };
    }
}

