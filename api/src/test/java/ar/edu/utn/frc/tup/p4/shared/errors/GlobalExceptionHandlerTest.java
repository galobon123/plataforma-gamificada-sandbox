package ar.edu.utn.frc.tup.p4.shared.errors;

import ar.edu.utn.frc.tup.p4.shared.web.RequestBodyTooLargeException;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link GlobalExceptionHandler}, verifying that every
 * response is serialized as {@code application/problem+json} and carries
 * the fields required by the API's documented Problem contract.
 */
class GlobalExceptionHandlerTest {

    /**
     * The handler under test.
     */
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(TestProblems.factory());

    @Test
    void handlesApiExceptionWithItsOwnStatusAndCode() {
        final ApiException ex = new ApiException(
                HttpStatus.BAD_REQUEST, ErrorCode.SANDBOX_UNSUPPORTED_LANGUAGE, "The profile is not in the catalog.");
        final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/sandbox/executions");

        final ResponseEntity<ProblemDetail> response = handler.handleApiException(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);

        final ProblemDetail body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(body.getTitle()).isEqualTo("SANDBOX_UNSUPPORTED_LANGUAGE");
        assertThat(body.getDetail()).isEqualTo("The profile is not in the catalog.");
        assertThat(body.getInstance()).hasToString("/api/sandbox/executions");
        assertThat(body.getProperties()).containsEntry("code", "SANDBOX_UNSUPPORTED_LANGUAGE");
        assertThat(body.getType()).hasToString("https://tpi.utn.frc/errors/sandbox-unsupported-language");
    }

    @Test
    void handlesApiExceptionWithRetryAfterHeaderForQueueFull() {
        final ApiException ex = new ApiException(
                HttpStatus.TOO_MANY_REQUESTS, ErrorCode.SANDBOX_QUEUE_FULL,
                "The execution queue has reached its capacity.", 30L);
        final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/sandbox/executions");

        final ResponseEntity<ProblemDetail> response = handler.handleApiException(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("30");

        final ProblemDetail body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
        assertThat(body.getTitle()).isEqualTo("SANDBOX_QUEUE_FULL");
        assertThat(body.getDetail()).isEqualTo("The execution queue has reached its capacity.");
        assertThat(body.getInstance()).hasToString("/api/sandbox/executions");
        assertThat(body.getProperties()).containsEntry("code", "SANDBOX_QUEUE_FULL");
        assertThat(body.getProperties()).containsEntry("params", Map.of("retryAfterSeconds", 30L));
        assertThat(body.getProperties()).containsEntry("errors", List.of());
        assertThat(body.getProperties()).containsEntry("timestamp", TestProblems.TIMESTAMP);
    }

    @Test
    void sendsTheParamsOfAnApiException() {
        final ApiException ex = new ApiException(HttpStatus.NOT_FOUND, ErrorCode.SANDBOX_EXECUTION_NOT_FOUND,
                "No execution exists with that identifier.", null, Map.of("executionId", "abc"));
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/sandbox/executions/abc");

        final ProblemDetail body = handler.handleApiException(ex, request).getBody();

        assertThat(body).isNotNull();
        assertThat(body.getProperties()).containsEntry("params", Map.of("executionId", "abc"));
        assertThat(handler.handleApiException(ex, request).getHeaders().getFirst("Retry-After")).isNull();
    }

    @Test
    void sendsTheFieldErrorsOfAnApiException() {
        final FieldViolation violation = new FieldViolation("suites[1].points",
                FieldErrorCode.VALIDATION_INVALID_VALUE, Map.of("rule", "NON_POSITIVE", "min", 1));
        final ApiException ex = new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                ErrorCode.SANDBOX_INVALID_GRADING_CONFIG, "The grading configuration has errors.",
                Map.of("errorCount", 1), List.of(violation));
        final MockHttpServletRequest request = new MockHttpServletRequest("POST",
                "/api/sandbox/grading/config/validate");

        final ResponseEntity<ProblemDetail> response = handler.handleApiException(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getProperties())
                .containsEntry("code", "SANDBOX_INVALID_GRADING_CONFIG")
                .containsEntry("params", Map.of("errorCount", 1))
                .containsEntry("errors", List.of(violation));
    }

    @Test
    void givesAnApiExceptionWithoutCodeTheCodeOfItsStatus() {
        final ApiException ex = new ApiException(HttpStatus.CONFLICT, null, "Conflict.");
        final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/sandbox/executions");

        final ProblemDetail body = handler.handleApiException(ex, request).getBody();

        assertThat(body).isNotNull();
        assertThat(body.getProperties()).containsEntry("code", "CONFLICT");
    }

    @Test
    void handlesUnexpectedExceptionAsGenericInternalErrorWithoutLeakingDetail() {
        final RuntimeException ex = new RuntimeException("db password is 12345");
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/sandbox/executions/123");

        final ResponseEntity<ProblemDetail> response = handler.handleUnexpectedException(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);

        final ProblemDetail body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
        assertThat(body.getTitle()).isEqualTo("INTERNAL_ERROR");
        assertThat(body.getDetail()).doesNotContain("12345");
        assertThat(body.getInstance()).hasToString("/api/sandbox/executions/123");
        assertThat(body.getProperties()).containsEntry("code", "INTERNAL_ERROR");
    }

    @Test
    void handlesMalformedRequestBodyAsBadRequestWithoutFieldErrors() {
        final HttpMessageNotReadableException ex =
                new HttpMessageNotReadableException("Cannot deserialize value", (org.springframework.http.HttpInputMessage) null);
        final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/sandbox/executions");

        final ResponseEntity<ProblemDetail> response = handler.handleMalformedRequestBody(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);

        final ProblemDetail body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(body.getTitle()).isEqualTo("BAD_REQUEST");
        assertThat(body.getInstance()).hasToString("/api/sandbox/executions");
        assertThat(body.getProperties()).containsEntry("code", "BAD_REQUEST");
    }

    @Test
    void handlesABodyCutByTheSizeCapAsPayloadTooLarge() {
        // Jackson and Spring wrap whatever the capped stream throws (issue #326).
        final HttpMessageNotReadableException ex = new HttpMessageNotReadableException("I/O error",
                new IllegalStateException("wrapped", new RequestBodyTooLargeException(1024)),
                (org.springframework.http.HttpInputMessage) null);
        final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/sandbox/executions/dry-run");

        final ResponseEntity<ProblemDetail> response = handler.handleMalformedRequestBody(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        final ProblemDetail body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getProperties()).containsEntry("code", "PAYLOAD_TOO_LARGE");
        assertThat(body.getProperties()).containsEntry("params", Map.of("max", 1024L));
    }

    @Test
    void handlesBeanValidationFailureAsValidationError() throws NoSuchMethodException {
        final Method dummyHandlerMethod = getClass().getDeclaredMethod("dummyHandler", String.class);
        final org.springframework.core.MethodParameter parameter =
                new org.springframework.core.MethodParameter(dummyHandlerMethod, 0);
        final BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "request");
        bindingResult.reject("NotBlank", "must not be blank");
        final MethodArgumentNotValidException ex = new MethodArgumentNotValidException(parameter, bindingResult);
        final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/sandbox/executions");

        final ResponseEntity<ProblemDetail> response = handler.handleInvalidRequestBody(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);

        final ProblemDetail body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(body.getTitle()).isEqualTo("VALIDATION_ERROR");
        assertThat(body.getInstance()).hasToString("/api/sandbox/executions");
        assertThat(body.getProperties()).containsEntry("code", "VALIDATION_ERROR");
        // A global error names no field, so it is not an errors[] entry.
        assertThat(body.getProperties()).containsEntry("errors", List.of());
    }

    @Test
    void handlesCorruptReportsColumnAsGenericInternalErrorWithoutLeakingContent() {
        final UUID id = UUID.randomUUID();
        final CorruptReportsColumnException ex = new CorruptReportsColumnException(id, 42,
                CorruptReportsColumnException.Reason.INVALID_JSON);
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/sandbox/executions/" + id);

        final Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        final ListAppender<ILoggingEvent> listAppender = new ListAppender<>();
        listAppender.start();
        logger.addAppender(listAppender);

        try {
            final ResponseEntity<ProblemDetail> response = handler.handleCorruptReportsColumnException(ex, request);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
            assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);

            final ProblemDetail body = response.getBody();
            assertThat(body).isNotNull();
            assertThat(body.getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
            assertThat(body.getTitle()).isEqualTo("INTERNAL_ERROR");
            assertThat(body.getDetail()).isEqualTo("An unexpected error occurred while processing the request.");
            assertThat(body.getProperties()).containsEntry("code", "INTERNAL_ERROR");
            assertThat(body.getInstance()).hasToString("/api/sandbox/executions/" + id);

            assertThat(listAppender.list).hasSize(1);
            final ILoggingEvent event = listAppender.list.get(0);
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getFormattedMessage()).isEqualTo("reports_column_corrupt executionId=" + id + " length=42");
            assertThat(event.getThrowableProxy()).isNull();
        } finally {
            logger.detachAppender(listAppender);
        }
    }

    @Test
    void handlesAccessDeniedAsForbiddenWithAccessDeniedCode() {
        final AccessDeniedException ex = new AccessDeniedException("Access is denied");
        final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/sandbox/executions");

        final ResponseEntity<ProblemDetail> response = handler.handleAccessDenied(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);

        final ProblemDetail body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(body.getTitle()).isEqualTo("FORBIDDEN");
        assertThat(body.getInstance()).hasToString("/api/sandbox/executions");
        assertThat(body.getProperties()).containsEntry("code", "FORBIDDEN");
        assertThat(body.getType()).hasToString("https://tpi.utn.frc/errors/forbidden");
    }

    @Test
    void handlesNoResourceFoundAsNotFound() {
        final NoResourceFoundException ex =
                new NoResourceFoundException(HttpMethod.GET, "actuator/health", "");
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health");

        final ResponseEntity<ProblemDetail> response = handler.handleNoResourceFound(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);

        final ProblemDetail body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getStatus()).isEqualTo(HttpStatus.NOT_FOUND.value());
        assertThat(body.getTitle()).isEqualTo("ROUTE_NOT_FOUND");
        assertThat(body.getInstance()).hasToString("/actuator/health");
        assertThat(body.getProperties()).containsEntry("code", "ROUTE_NOT_FOUND");
    }

    @Test
    void handlesUnsupportedMethodAsMethodNotAllowedWithAllowHeader() {
        final HttpRequestMethodNotSupportedException ex =
                new HttpRequestMethodNotSupportedException("POST", List.of("GET"));
        final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/sandbox/public/ping");

        final ResponseEntity<ProblemDetail> response = handler.handleUnexpectedException(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(response.getHeaders().getAllow()).containsExactly(HttpMethod.GET);

        final ProblemDetail body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getStatus()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED.value());
        assertThat(body.getProperties()).containsEntry("code", "METHOD_NOT_ALLOWED");
        assertThat(body.getType()).hasToString("https://tpi.utn.frc/errors/method-not-allowed");
        assertThat(body.getProperties()).containsEntry("params", Map.of("method", "POST", "allowed", List.of("GET")));
    }

    @Test
    void closesTheCodeOfAStatusWithoutOneByItsClass() {
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/sandbox/executions");

        final ProblemDetail teapot = handler.handleUnexpectedException(
                new ResponseStatusException(HttpStatus.I_AM_A_TEAPOT), request).getBody();
        final ProblemDetail badGateway = handler.handleUnexpectedException(
                new ResponseStatusException(HttpStatus.BAD_GATEWAY), request).getBody();

        assertThat(teapot).isNotNull();
        assertThat(teapot.getProperties()).containsEntry("code", "BAD_REQUEST");
        assertThat(badGateway).isNotNull();
        assertThat(badGateway.getProperties()).containsEntry("code", "INTERNAL_ERROR");
    }

    @Test
    void handlesResponseStatusExceptionWithItsOwnStatusAndReason() {
        final ResponseStatusException ex =
                new ResponseStatusException(HttpStatus.CONFLICT, "The job is already claimed.");
        final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/sandbox/public/grading-jobs/1");

        final ResponseEntity<ProblemDetail> response = handler.handleUnexpectedException(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        final ProblemDetail body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getDetail()).isEqualTo("The job is already claimed.");
        assertThat(body.getProperties()).containsEntry("code", "CONFLICT");
        assertThat(body.getInstance()).hasToString("/api/sandbox/public/grading-jobs/1");
    }

    @Test
    void handlesServerSideResponseStatusExceptionWithoutLeakingItsReason() {
        final ResponseStatusException ex =
                new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "db host 10.0.0.5 is down");
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/sandbox/executions");

        final ResponseEntity<ProblemDetail> response = handler.handleUnexpectedException(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        final ProblemDetail body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getDetail()).doesNotContain("10.0.0.5");
        assertThat(body.getProperties()).containsEntry("code", "SERVICE_UNAVAILABLE");
    }

    @Test
    void reportsAMissingHeaderAsAValidationErrorOnThatHeader() throws NoSuchMethodException {
        final org.springframework.core.MethodParameter parameter = new org.springframework.core.MethodParameter(
                getClass().getDeclaredMethod("dummyHandler", String.class), 0);
        final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/sandbox/executions");

        final ProblemDetail body = handler.handleMissingRequestValue(
                new MissingRequestHeaderException("X-Trace", parameter), request).getBody();

        assertThat(body).isNotNull();
        assertThat(body.getStatus()).isEqualTo(400);
        assertThat(body.getProperties()).containsEntry("code", "VALIDATION_ERROR");
        assertThat(body.getProperties()).containsEntry("errors", List.of(
                new FieldViolation("X-Trace", FieldErrorCode.VALIDATION_REQUIRED, Map.of())));
    }

    @Test
    void reportsAMissingQueryParameterAsAValidationErrorOnThatParameter() {
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/sandbox/executions");

        final ProblemDetail body = handler.handleMissingRequestValue(
                new MissingServletRequestParameterException("page", "int"), request).getBody();

        assertThat(body).isNotNull();
        assertThat(body.getProperties()).containsEntry("errors", List.of(
                new FieldViolation("page", FieldErrorCode.VALIDATION_REQUIRED, Map.of())));
    }

    @Test
    void reportsAnUnconvertibleParameterAsAnInvalidFormatWithoutItsValue() throws NoSuchMethodException {
        final org.springframework.core.MethodParameter parameter = new org.springframework.core.MethodParameter(
                getClass().getDeclaredMethod("dummyHandler", String.class), 0);
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/sandbox/public/grading-jobs/1");

        final ProblemDetail body = handler.handleTypeMismatch(new MethodArgumentTypeMismatchException(
                "99999999999999999999", Long.class, "id", parameter, new NumberFormatException()), request).getBody();

        assertThat(body).isNotNull();
        assertThat(body.getStatus()).isEqualTo(400);
        assertThat(body.getProperties()).containsEntry("code", "VALIDATION_ERROR");
        assertThat(body.getProperties()).containsEntry("errors", List.of(
                new FieldViolation("id", FieldErrorCode.VALIDATION_INVALID_FORMAT, Map.of())));
        assertThat(body.getDetail()).doesNotContain("99999999999999999999");
    }

    @SuppressWarnings("unused")
    private void dummyHandler(@RequestBody final String body) {
        // used only to obtain a MethodParameter for the validation test above
    }
}
