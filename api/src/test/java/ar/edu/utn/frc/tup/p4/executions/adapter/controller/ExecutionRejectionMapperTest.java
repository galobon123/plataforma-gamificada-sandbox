package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Prueba el mapeo ErrorCode -> HttpStatus de los codigos alcanzables por el camino source.
 */
class ExecutionRejectionMapperTest {

    private final ExecutionRejectionMapper mapper = new ExecutionRejectionMapper();

    @ParameterizedTest
    @CsvSource({
            "SANDBOX_UNSUPPORTED_LANGUAGE, UNPROCESSABLE_ENTITY",
            "SANDBOX_MISSING_IDEMPOTENCY_KEY, UNPROCESSABLE_ENTITY",
            "SANDBOX_IDEMPOTENCY_CONFLICT, CONFLICT",
            "SANDBOX_STUDENT_LIMIT_EXCEEDED, TOO_MANY_REQUESTS",
            "SANDBOX_QUEUE_FULL, TOO_MANY_REQUESTS"
    })
    void mapsEachReachableCodeToItsDocumentedStatus(final ErrorCode code, final HttpStatus expectedStatus) {
        final ApiException exception = mapper.toApiException(code);

        assertEquals(expectedStatus, exception.getStatus());
        assertEquals(code, exception.getCode());
    }

    @Test
    void rejectsACodeThatIsNotReachableByThePartialChain() {
        assertThrows(IllegalStateException.class, () -> mapper.toApiException(ErrorCode.SANDBOX_EXECUTION_NOT_FOUND));
    }

    @Test
    void carriesTheRetryAfterSecondsForQueueFull() {
        final ApiException exception = mapper.toApiException(ErrorCode.SANDBOX_QUEUE_FULL, 30L);

        assertEquals(30L, exception.getRetryAfterSeconds());
    }

    @Test
    void leavesRetryAfterSecondsNullWhenNotProvided() {
        final ApiException exception = mapper.toApiException(ErrorCode.SANDBOX_STUDENT_LIMIT_EXCEEDED);

        assertNull(exception.getRetryAfterSeconds());
    }

    @Test
    void carriesRetryAfterAndParamsWhenBothProvided() {
        final java.util.Map<String, Object> params = java.util.Map.of("in_flight", 3L, "limit", 3);
        final ApiException exception = mapper.toApiException(
                ErrorCode.SANDBOX_STUDENT_LIMIT_EXCEEDED, 60L, params);

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, exception.getStatus());
        assertEquals(ErrorCode.SANDBOX_STUDENT_LIMIT_EXCEEDED, exception.getCode());
        assertEquals(60L, exception.getRetryAfterSeconds());
        assertEquals(3L, exception.getParams().get("in_flight"));
        assertEquals(3, exception.getParams().get("limit"));
    }
}
