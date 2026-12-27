package io.github.mohammadm01.ismtimetables.config;

import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Minimal RFC 9457 ProblemDetail exception handler for the backend foundation.
 * Ensures unexpected failures never expose stack traces, SQL, or secrets.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(NoResourceFoundException.class)
    ProblemDetail handleNotFound(NoResourceFoundException ex) {
        return createProblem(
                HttpStatus.NOT_FOUND,
                "Resource not found",
                "The requested resource does not exist.",
                "RESOURCE_NOT_FOUND"
        );
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        return createProblem(
                HttpStatus.BAD_REQUEST,
                "Validation failed",
                "The request contains invalid input fields.",
                "VALIDATION_FAILED"
        );
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail handleUnexpected(Exception ex) {
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        log.error("Unhandled request failure [correlationId={}, exceptionType={}]",
                correlationId, ex.getClass().getSimpleName());
        return createProblem(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Internal server error",
                "An unexpected error occurred. Reference the correlation ID when reporting this issue.",
                "INTERNAL_ERROR"
        );
    }

    static ProblemDetail createProblem(HttpStatus status, String title, String detail, String code) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create("urn:ism-timetables:error:" + code.toLowerCase()));
        problem.setTitle(title);
        problem.setProperty("code", code);
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (correlationId != null) {
            problem.setProperty("correlationId", correlationId);
        }
        return problem;
    }
}
