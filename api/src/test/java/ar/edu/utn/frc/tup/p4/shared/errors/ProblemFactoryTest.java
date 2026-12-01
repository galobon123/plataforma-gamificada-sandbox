package ar.edu.utn.frc.tup.p4.shared.errors;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The common error shape of issue #287, as {@link ProblemFactory} builds it
 * and the two ways it leaves the API: a {@code ResponseEntity} (advices)
 * and {@link ProblemResponseWriter} (filter chain).
 */
class ProblemFactoryTest {

    private static final String URI = "/api/sandbox/executions";

    private final ProblemFactory problems = TestProblems.factory();

    @Test
    void buildsEveryMemberOfTheContract() {
        final ProblemDetail body = problems.of(HttpStatus.CONFLICT, ErrorCode.SANDBOX_IDEMPOTENCY_CONFLICT,
                "La clave ya fue utilizada.", URI).body();

        assertThat(body.getStatus()).isEqualTo(409);
        assertThat(body.getTitle()).isEqualTo("SANDBOX_IDEMPOTENCY_CONFLICT");
        assertThat(body.getDetail()).isEqualTo("La clave ya fue utilizada.");
        assertThat(body.getInstance()).hasToString(URI);
        assertThat(body.getType()).hasToString("https://tpi.utn.frc/errors/sandbox-idempotency-conflict");
        assertThat(body.getProperties()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "code", "SANDBOX_IDEMPOTENCY_CONFLICT", "params", Map.of(), "errors", List.of(),
                "timestamp", TestProblems.TIMESTAMP));
    }

    @Test
    void stampsTheTimeInWholeSecondsWithZone() {
        final Object timestamp = problems.of(HttpStatus.CONFLICT, ErrorCode.CONFLICT, "x", URI)
                .body().getProperties().get("timestamp");

        assertThat(timestamp).isEqualTo("2026-10-12T15:04:05Z");
    }

    @Test
    void keepsTheParamsInInsertionOrderAndLeavesNullsOut() {
        final ProblemDetail body = problems.of(HttpStatus.CONFLICT, ErrorCode.SANDBOX_STALE_CLAIM, "x", URI)
                .param("jobId", 7L)
                .param("absent", null)
                .params(Map.of("executionId", "e-1"))
                .body();

        final Map<?, ?> params = (Map<?, ?>) body.getProperties().get("params");
        assertThat(new ArrayList<Object>(params.keySet())).containsExactly("jobId", "executionId");
        assertThat(params.get("jobId")).isEqualTo(7L);
    }

    @Test
    void sendsTheRetryAfterBothAsHeaderAndAsParam() {
        final ResponseEntity<ProblemDetail> response = problems.of(HttpStatus.TOO_MANY_REQUESTS,
                ErrorCode.SANDBOX_QUEUE_FULL, "x", URI).retryAfter(30L).response();

        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("30");
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getProperties()).containsEntry("params", Map.of("retryAfterSeconds", 30L));
    }

    @Test
    void sendsNoRetryAfterWhenThereIsNone() {
        final ResponseEntity<ProblemDetail> response = problems.of(HttpStatus.TOO_MANY_REQUESTS,
                ErrorCode.SANDBOX_QUEUE_FULL, "x", URI).retryAfter(null).response();

        assertThat(response.getHeaders().containsHeader("Retry-After")).isFalse();
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getProperties()).containsEntry("params", Map.of());
    }

    @Test
    void carriesTheFieldErrors() {
        final FieldViolation violation = new FieldViolation("source.repo", FieldErrorCode.VALIDATION_TOO_LONG,
                Map.of("max", 200));

        final ProblemDetail body = problems.of(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR, "x", URI)
                .errors(List.of(violation)).body();

        assertThat(body.getProperties()).containsEntry("errors", List.of(violation));
    }

    @Test
    void stillAnswersWhenThePathIsNotAValidUri() {
        final ProblemDetail body = problems.of(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "x", "/a b|c").body();

        assertThat(body.getInstance()).hasToString("/a%20b%7Cc");
    }

    @Test
    void writesTheSameShapeOntoAServletResponse() throws Exception {
        final ObjectMapper mapper = new ObjectMapper();
        final ProblemResponseWriter writer = new ProblemResponseWriter(mapper, problems);
        final MockHttpServletResponse response = new MockHttpServletResponse();

        writer.write(response, problems.of(HttpStatus.TOO_MANY_REQUESTS, ErrorCode.RATE_LIMITED, "x", URI)
                .retryAfter(5L));

        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(response.getHeader("Retry-After")).isEqualTo("5");
        final Map<?, ?> json = mapper.readValue(response.getContentAsString(), Map.class);
        assertThat(new ArrayList<Object>(json.keySet())).containsExactly(
                "type", "title", "status", "detail", "instance", "code", "params", "errors", "timestamp");
        assertThat(json.get("params")).isEqualTo(Map.of("retryAfterSeconds", 5));
        assertThat(json.get("errors")).isEqualTo(List.of());
    }
}
