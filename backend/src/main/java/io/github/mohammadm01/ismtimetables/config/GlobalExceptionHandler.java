package io.github.mohammadm01.ismtimetables.config;

import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * RFC 9457 Problem Details exception handler aligned strictly with {@code docs/api/openapi.yaml}
 * and {@code docs/api/error-catalog.md} ({@code errorCode}, {@code correlationId}, {@code instance},
 * {@code fieldErrors}, {@code 422} for validation, {@code 400} for malformed input).
 * Never exposes stack traces, SQL, constraint names, or credentials.
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> handleApiException(ApiException ex, HttpServletRequest request) {
        ProblemDetail problem = createProblem(
                ex.status(),
                ex.status().getReasonPhrase(),
                ex.getMessage(),
                ex.errorCode(),
                request
        );
        if (!ex.fieldErrors().isEmpty()) {
            problem.setProperty("fieldErrors", ex.fieldErrors());
        }
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(ex.status());
        if (ex.retryAfterSeconds() != null) {
            builder.header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.retryAfterSeconds()));
        }
        return builder.body(problem);
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    ProblemDetail handleOptimisticLock(ObjectOptimisticLockingFailureException ex, HttpServletRequest request) {
        return createProblem(
                HttpStatus.PRECONDITION_FAILED,
                "Precondition failed",
                "This item was updated in another session. Reload to see the latest version.",
                "PRECONDITION_FAILED",
                request
        );
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ProblemDetail> handleMethodNotAllowed(
            HttpRequestMethodNotSupportedException ex,
            HttpServletRequest request
    ) {
        ProblemDetail problem = createProblem(
                HttpStatus.METHOD_NOT_ALLOWED,
                "Method not allowed",
                "This HTTP method is not supported for the requested resource.",
                "METHOD_NOT_ALLOWED",
                request
        );
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED);
        if (ex.getSupportedHttpMethods() != null && !ex.getSupportedHttpMethods().isEmpty()) {
            builder.allow(ex.getSupportedHttpMethods().toArray(org.springframework.http.HttpMethod[]::new));
        }
        return builder.body(problem);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ProblemDetail handleNotFound(NoResourceFoundException ex, HttpServletRequest request) {
        return createProblem(
                HttpStatus.NOT_FOUND,
                "Not found",
                "The requested resource was not found.",
                "RESOURCE_NOT_FOUND",
                request
        );
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ProblemDetail handleMalformed(Exception ex, HttpServletRequest request) {
        return createProblem(
                HttpStatus.BAD_REQUEST,
                "Malformed request",
                "The request could not be read. Check your inputs.",
                "MALFORMED_REQUEST",
                request
        );
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail handleValidation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        List<ApiException.FieldViolation> fieldErrors = ex.getBindingResult().getFieldErrors().stream()
                .map(GlobalExceptionHandler::toFieldViolation)
                .toList();
        ProblemDetail problem = createProblem(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "Validation failed",
                "One or more fields are invalid.",
                "VALIDATION_FAILED",
                request
        );
        problem.setProperty("fieldErrors", fieldErrors);
        return problem;
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail handleUnexpected(Exception ex, HttpServletRequest request) {
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        log.error("Unhandled request failure [correlationId={}, exceptionType={}]",
                correlationId, ex.getClass().getSimpleName());
        return createProblem(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Internal server error",
                "Something went wrong on our side. Share the reference ID if the issue persists.",
                "INTERNAL_ERROR",
                request
        );
    }

    private static ApiException.FieldViolation toFieldViolation(FieldError err) {
        return new ApiException.FieldViolation(
                err.getField(),
                err.getCode() != null ? err.getCode() : "INVALID",
                err.getDefaultMessage() != null ? err.getDefaultMessage() : "Invalid value."
        );
    }

    static ProblemDetail createProblem(
            HttpStatus status,
            String title,
            String detail,
            String errorCode,
            HttpServletRequest request
    ) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create("https://ism-timetables.example/errors/"
                + errorCode.toLowerCase().replace('_', '-')));
        problem.setTitle(title);
        if (request != null && request.getRequestURI() != null) {
            problem.setInstance(URI.create(request.getRequestURI()));
        }
        problem.setProperty("errorCode", errorCode);
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (correlationId != null) {
            problem.setProperty("correlationId", correlationId);
        }
        return problem;
    }
}
