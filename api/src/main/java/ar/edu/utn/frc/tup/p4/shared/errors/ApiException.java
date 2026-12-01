package ar.edu.utn.frc.tup.p4.shared.errors;

import lombok.Getter;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;

/**
 * Base exception for API errors reported via {@code application/problem+json}.
 */
@Getter
public class ApiException extends RuntimeException {

    /**
     * Serialization version identifier.
     */
    private static final long serialVersionUID = 1L;

    /**
     * HTTP status to respond with.
     */
    private final HttpStatus status;

    /**
     * Stable documented error code.
     */
    private final ErrorCode code;

    /**
     * Suggested retry delay in seconds.
     */
    private final Long retryAfterSeconds;

    /**
     * Variable data of the error, sent as the problem's {@code params}
     * instead of being concatenated into the detail (issue #287).
     */
    private final transient Map<String, Object> params;

    /**
     * Invalid fields, sent as the problem's {@code errors}; empty unless the
     * error lists them one by one (HU-8.3-T3).
     */
    private final transient List<FieldViolation> fieldErrors;

    /**
     * @param httpStatus HTTP status
     * @param errorCode error code
     * @param detail error detail message
     */
    public ApiException(final HttpStatus httpStatus, final ErrorCode errorCode, final String detail) {
        this(httpStatus, errorCode, detail, null, Map.of());
    }

    /**
     * @param httpStatus HTTP status
     * @param errorCode error code
     * @param detail error detail message
     * @param retryAfter retry wait time in seconds
     */
    public ApiException(final HttpStatus httpStatus, final ErrorCode errorCode,
                        final String detail, final Long retryAfter) {
        this(httpStatus, errorCode, detail, retryAfter, Map.of());
    }

    /**
     * @param httpStatus HTTP status
     * @param errorCode error code
     * @param detail error detail message
     * @param retryAfter retry wait time in seconds, or null
     * @param errorParams variable data of the error, by camelCase name
     */
    public ApiException(final HttpStatus httpStatus, final ErrorCode errorCode,
                        final String detail, final Long retryAfter, final Map<String, Object> errorParams) {
        super(detail);
        this.status = httpStatus;
        this.code = errorCode;
        this.retryAfterSeconds = retryAfter;
        this.params = Map.copyOf(errorParams);
        this.fieldErrors = List.of();
    }

    /**
     * @param httpStatus HTTP status
     * @param errorCode error code
     * @param detail error detail message
     * @param errorParams variable data of the error, by camelCase name
     * @param violations the invalid fields
     */
    public ApiException(final HttpStatus httpStatus, final ErrorCode errorCode, final String detail,
                        final Map<String, Object> errorParams, final List<FieldViolation> violations) {
        super(detail);
        this.status = httpStatus;
        this.code = errorCode;
        this.retryAfterSeconds = null;
        this.params = Map.copyOf(errorParams);
        this.fieldErrors = List.copyOf(violations);
    }

    /**
     * @param httpStatus HTTP status
     * @param errorCode error code
     * @param detail error detail message
     * @param cause underlying exception cause
     */
    public ApiException(final HttpStatus httpStatus, final ErrorCode errorCode,
                        final String detail, final Throwable cause) {
        super(detail, cause);
        this.status = httpStatus;
        this.code = errorCode;
        this.retryAfterSeconds = null;
        this.params = Map.of();
        this.fieldErrors = List.of();
    }
}
