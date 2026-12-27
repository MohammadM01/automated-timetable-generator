package io.github.mohammadm01.ismtimetables.shared.error;

import java.util.List;
import org.springframework.http.HttpStatus;

/**
 * Typed application exception mapped directly to an RFC 9457 ProblemDetail response.
 * Messages must always be safe for end users (zero SQL, secrets, or foreign-tenant signals).
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String errorCode;
    private final List<FieldViolation> fieldErrors;
    private final Long retryAfterSeconds;

    public ApiException(HttpStatus status, String errorCode, String safeDetail) {
        this(status, errorCode, safeDetail, List.of(), null);
    }

    public ApiException(HttpStatus status, String errorCode, String safeDetail, List<FieldViolation> fieldErrors) {
        this(status, errorCode, safeDetail, fieldErrors, null);
    }

    public ApiException(HttpStatus status, String errorCode, String safeDetail, Long retryAfterSeconds) {
        this(status, errorCode, safeDetail, List.of(), retryAfterSeconds);
    }

    private ApiException(
            HttpStatus status,
            String errorCode,
            String safeDetail,
            List<FieldViolation> fieldErrors,
            Long retryAfterSeconds
    ) {
        super(safeDetail);
        this.status = status;
        this.errorCode = errorCode;
        this.fieldErrors = List.copyOf(fieldErrors);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public HttpStatus status() {
        return status;
    }

    public String errorCode() {
        return errorCode;
    }

    public List<FieldViolation> fieldErrors() {
        return fieldErrors;
    }

    public Long retryAfterSeconds() {
        return retryAfterSeconds;
    }

    public record FieldViolation(String field, String code, String message) {
    }
}
