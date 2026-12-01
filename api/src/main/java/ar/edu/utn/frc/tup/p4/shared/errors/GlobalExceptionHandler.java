package ar.edu.utn.frc.tup.p4.shared.errors;

import ar.edu.utn.frc.tup.p4.shared.web.RequestBodyTooLargeException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Global exception handler that serializes every API error response
 * as {@code application/problem+json} (RFC 9457), with the shape of the
 * platform's common error contract (issue #287), built by
 * {@link ProblemFactory}.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * Logger used to record the real cause of unexpected failures
     * server-side, without exposing it to the client.
     */
    private static final Logger LOGGER = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /**
     * Detail message returned for unexpected failures. It intentionally
     * omits any internal implementation detail.
     */
    private static final String INTERNAL_ERROR_DETAIL = "An unexpected error occurred while processing the request.";

    /**
     * Detail message returned when the request body cannot be read.
     */
    private static final String UNREADABLE_BODY_DETAIL = "The request body is not valid JSON of the expected shape.";

    /**
     * Detail message returned when the request body passes the size cap;
     * {@code params.max} says how many bytes are accepted.
     */
    private static final String TOO_LARGE_DETAIL = "The request body exceeds the accepted size.";

    /**
     * Detail message returned when fields, headers or parameters fail
     * validation; {@code errors[]} says which.
     */
    private static final String VALIDATION_DETAIL = "The request has invalid values; see errors.";

    /** Builds every problem body. */
    private final ProblemFactory problems;

    /**
     * @param problemFactory builds the problem bodies
     */
    public GlobalExceptionHandler(final ProblemFactory problemFactory) {
        this.problems = problemFactory;
    }

    /**
     * Handles documented API errors, honoring their status and stable code.
     *
     * @param ex the API exception raised by application code
     * @param request the request that triggered the error
     * @return a problem+json response matching the exception's status and code
     */
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ProblemDetail> handleApiException(
            final ApiException ex, final HttpServletRequest request) {
        final ErrorCode code = ex.getCode() != null ? ex.getCode() : ErrorCode.forStatus(ex.getStatus());
        return problems.of(ex.getStatus(), code, ex.getMessage(), request)
                .params(ex.getParams())
                .errors(ex.getFieldErrors())
                .retryAfter(ex.getRetryAfterSeconds())
                .response();
    }

    /**
     * Handles a malformed or unreadable request body as a 400 (PR #30, T8),
     * instead of an uncaught deserialization error falling to the catch-all.
     *
     * A body cut by the size cap is a 413 instead (issue #326).
     *
     * @param ex the message conversion failure raised while reading the body
     * @param request the request that triggered the error
     * @return a problem+json response with {@code BAD_REQUEST}: there are no
     *         fields to report, since the body was never read into them
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> handleMalformedRequestBody(
            final HttpMessageNotReadableException ex, final HttpServletRequest request) {
        final RequestBodyTooLargeException tooLarge = tooLargeCauseOf(ex);
        if (tooLarge != null) {
            return problems.of(HttpStatus.PAYLOAD_TOO_LARGE, ErrorCode.PAYLOAD_TOO_LARGE,
                    TOO_LARGE_DETAIL, request).param("max", tooLarge.getMaxBytes()).response();
        }
        return problems.of(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST,
                UNREADABLE_BODY_DETAIL, request).response();
    }

    // Jackson and Spring wrap what the capped stream throws, at a depth that
    // depends on where the read stopped: look along the whole cause chain.
    private static RequestBodyTooLargeException tooLargeCauseOf(final Throwable ex) {
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof RequestBodyTooLargeException tooLarge) {
                return tooLarge;
            }
        }
        return null;
    }

    /**
     * Handles a request body that fails Bean Validation as a 400 (PR #30,
     * T9), so invalid requests fail fast at the HTTP layer.
     *
     * @param ex the validation failure raised for the request body
     * @param request the request that triggered the error
     * @return a problem+json response with one {@code errors[]} entry per invalid field
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleInvalidRequestBody(
            final MethodArgumentNotValidException ex, final HttpServletRequest request) {
        return problems.of(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR,
                VALIDATION_DETAIL, request)
                .errors(FieldViolations.of(ex))
                .response();
    }

    /**
     * Handles a handler parameter failing Bean Validation (header, query or
     * path, e.g. the Idempotency-Key length cap, issue #214, pt. 5).
     *
     * @param ex the validation failure raised for a handler parameter
     * @param request the request that triggered the error
     * @return a problem+json response with one {@code errors[]} entry per invalid field
     */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ProblemDetail> handleInvalidRequestParameter(
            final HandlerMethodValidationException ex, final HttpServletRequest request) {
        return problems.of(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR,
                VALIDATION_DETAIL, request)
                .errors(FieldViolations.of(ex))
                .response();
    }

    /**
     * Handles a missing required header or query parameter as a validation
     * error on that one field (issue #287), not as a bare 400.
     *
     * @param ex the missing header or parameter
     * @param request the request that triggered the error
     * @return a problem+json response with one {@code VALIDATION_REQUIRED} entry
     */
    @ExceptionHandler({MissingRequestHeaderException.class, MissingServletRequestParameterException.class})
    public ResponseEntity<ProblemDetail> handleMissingRequestValue(
            final ServletRequestBindingException ex, final HttpServletRequest request) {
        final String name = ex instanceof MissingRequestHeaderException header
                ? header.getHeaderName()
                : ((MissingServletRequestParameterException) ex).getParameterName();
        return problems.of(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR, VALIDATION_DETAIL, request)
                .errors(List.of(new FieldViolation(name, FieldErrorCode.VALIDATION_REQUIRED, Map.of())))
                .response();
    }

    /**
     * Handles a path variable, header or parameter that cannot be converted
     * to its type, such as a job id that passes {@code \d+} but overflows a
     * {@code long}. Without this it fell to the catch-all as a 500.
     *
     * @param ex the conversion failure; the rejected value is not echoed
     * @param request the request that triggered the error
     * @return a problem+json response with one {@code VALIDATION_INVALID_FORMAT} entry
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ProblemDetail> handleTypeMismatch(
            final MethodArgumentTypeMismatchException ex, final HttpServletRequest request) {
        return problems.of(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR, VALIDATION_DETAIL, request)
                .errors(List.of(new FieldViolation(ex.getName(), FieldErrorCode.VALIDATION_INVALID_FORMAT, Map.of())))
                .response();
    }

    /**
     * Handles a corrupt reports column as a generic internal error,
     * logging the execution id without leaking the corrupt content.
     *
     * @param ex the exception containing the execution id
     * @param request the request that triggered the error
     * @return a problem+json response with a generic internal error code
     */
    @ExceptionHandler(CorruptReportsColumnException.class)
    public ResponseEntity<ProblemDetail> handleCorruptReportsColumnException(
            final CorruptReportsColumnException ex, final HttpServletRequest request) {
        LOGGER.error("reports_column_corrupt executionId={} length={}",
                ex.getExecutionId(), ex.getColumnLength());
        return problems.of(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.INTERNAL_ERROR,
                INTERNAL_ERROR_DETAIL, request).response();
    }

    /**
     * Handles a {@code @PreAuthorize} denial as a 403 (issue #108).
     *
     * @param ex the authorization denial raised by method security
     * @param request the request that triggered the error
     * @return a problem+json response with an access-denied code
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleAccessDenied(
            final AccessDeniedException ex, final HttpServletRequest request) {
        // Thrown deep inside the dispatch, so it reaches this advice instead of
        // Spring Security's AccessDeniedHandler, which only sees a denial
        // raised at the filter-chain level (before the DispatcherServlet).
        return problems.of(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN,
                "The authenticated principal is not allowed to perform this action.", request).response();
    }

    /**
     * Handles an unmapped path as a 404, before the catch-all below
     * turns it into a false 500.
     *
     * @param ex the exception Spring raises for an unmapped path
     * @param request the request that triggered the error
     * @return a problem+json response with a not-found code
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ProblemDetail> handleNoResourceFound(
            final NoResourceFoundException ex, final HttpServletRequest request) {
        return problems.of(HttpStatus.NOT_FOUND, ErrorCode.ROUTE_NOT_FOUND,
                "The requested resource does not exist.", request).response();
    }

    // ErrorResponse is an interface, not a Throwable, so it cannot be an
    // @ExceptionHandler target: it is resolved here, before the generic 500.
    /**
     * Handles any uncatalogued exception: an {@link ErrorResponse} keeps its
     * status (issue #225), anything else is a generic 500 that leaks nothing.
     *
     * @param ex the unexpected exception
     * @param request the request that triggered the error
     * @return a problem+json response with the exception's status, or a 500
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpectedException(
            final Exception ex, final HttpServletRequest request) {
        if (ex instanceof ErrorResponse errorResponse) {
            final HttpStatus status = HttpStatus.resolve(errorResponse.getStatusCode().value());
            if (status != null) {
                return handleErrorResponse(status, ex, errorResponse, request);
            }
        }
        LOGGER.error("Unexpected error while processing request", ex);
        return problems.of(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.INTERNAL_ERROR,
                INTERNAL_ERROR_DETAIL, request).response();
    }

    private ResponseEntity<ProblemDetail> handleErrorResponse(final HttpStatus status,
            final Exception ex, final ErrorResponse errorResponse, final HttpServletRequest request) {
        final String detail;
        if (status.is5xxServerError()) {
            LOGGER.error("Server error while processing request", ex);
            detail = status.getReasonPhrase();
        } else {
            detail = errorResponse.getBody().getDetail();
        }
        final ProblemFactory.Builder problem = problems.of(status, ErrorCode.forStatus(status), detail, request)
                .headers(errorResponse.getHeaders());
        if (ex instanceof HttpRequestMethodNotSupportedException unsupported) {
            problem.param("method", unsupported.getMethod());
            final Set<HttpMethod> allowed = unsupported.getSupportedHttpMethods();
            if (allowed != null) {
                problem.param("allowed", allowed.stream().map(HttpMethod::name).sorted().toList());
            }
        }
        return problem.response();
    }
}
