package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.DryRunLimitDecision;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunLimitRejectedException;
import ar.edu.utn.frc.tup.p4.shared.errors.TestProblems;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link DryRunExceptionHandler}.
 */
class DryRunExceptionHandlerTest {

    private static final String ENDPOINT = "/api/sandbox/executions/dry-run";

    private final Clock clock = Clock.fixed(TestProblems.NOW, ZoneOffset.UTC);

    private final DryRunExceptionHandler handler = new DryRunExceptionHandler(TestProblems.factory(), clock);

    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", ENDPOINT);

    @Test
    @DisplayName("Maps rate-limited rejection to HTTP 429 with Retry-After header and params")
    void mapsRateLimitedRejection() {
        final Instant retryAfter = TestProblems.NOW.plus(Duration.ofMinutes(45));
        final DryRunLimitRejectedException ex = new DryRunLimitRejectedException(
                DryRunLimitDecision.rateLimited(retryAfter));

        final ResponseEntity<ProblemDetail> response = handler.handleLimitRejected(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("2700");

        final ProblemDetail body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getStatus()).isEqualTo(429);
        assertThat(body.getTitle()).isEqualTo("SANDBOX_DRY_RUN_RATE_LIMITED");
        assertThat(body.getInstance()).hasToString(ENDPOINT);
        assertThat(body.getProperties()).containsEntry("code", "SANDBOX_DRY_RUN_RATE_LIMITED");
        assertThat(body.getProperties()).containsEntry("params", Map.of("retryAfterSeconds", 2700L));
        assertThat(body.getProperties()).containsEntry("timestamp", TestProblems.TIMESTAMP);
    }

    @Test
    @DisplayName("Maps in-progress rejection to HTTP 429 with Retry-After header and params")
    void mapsInProgressRejection() {
        final Instant retryAfter = TestProblems.NOW.plus(Duration.ofSeconds(30));
        final DryRunLimitRejectedException ex = new DryRunLimitRejectedException(
                DryRunLimitDecision.inProgress(retryAfter));

        final ResponseEntity<ProblemDetail> response = handler.handleLimitRejected(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("30");

        final ProblemDetail body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getStatus()).isEqualTo(429);
        assertThat(body.getTitle()).isEqualTo("SANDBOX_DRY_RUN_IN_PROGRESS");
        assertThat(body.getProperties()).containsEntry("code", "SANDBOX_DRY_RUN_IN_PROGRESS");
        assertThat(body.getProperties()).containsEntry("params", Map.of("retryAfterSeconds", 30L));
    }

    @Test
    @DisplayName("Rounds fractional seconds up to next integer")
    void roundsFractionalSecondsUp() {
        // 29.001 seconds must round up to 30 seconds
        final Instant retryAfter = TestProblems.NOW.plusMillis(29001);
        final DryRunLimitRejectedException ex = new DryRunLimitRejectedException(
                DryRunLimitDecision.rateLimited(retryAfter));

        final ResponseEntity<ProblemDetail> response = handler.handleLimitRejected(ex, request);

        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("30");
        assertThat(response.getBody().getProperties()).containsEntry("params", Map.of("retryAfterSeconds", 30L));
    }

    @Test
    @DisplayName("Rounds 1 millisecond wait up to 1 second minimum")
    void roundsOneMillisecondUpToOneSecond() {
        final Instant retryAfter = TestProblems.NOW.plusMillis(1);
        final DryRunLimitRejectedException ex = new DryRunLimitRejectedException(
                DryRunLimitDecision.inProgress(retryAfter));

        final ResponseEntity<ProblemDetail> response = handler.handleLimitRejected(ex, request);

        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");
        assertThat(response.getBody().getProperties()).containsEntry("params", Map.of("retryAfterSeconds", 1L));
    }

    @Test
    @DisplayName("Exact second boundaries are preserved without over-rounding")
    void exactSecondBoundaries() {
        // Exactly 1000 ms is 1 second
        final Instant oneSecond = TestProblems.NOW.plusMillis(1000);
        final ResponseEntity<ProblemDetail> res1 = handler.handleLimitRejected(
                new DryRunLimitRejectedException(DryRunLimitDecision.inProgress(oneSecond)), request);
        assertThat(res1.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");

        // 1001 ms rounds up to 2 seconds
        final Instant justOverOne = TestProblems.NOW.plusMillis(1001);
        final ResponseEntity<ProblemDetail> res2 = handler.handleLimitRejected(
                new DryRunLimitRejectedException(DryRunLimitDecision.inProgress(justOverOne)), request);
        assertThat(res2.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("2");
    }

    @Test
    @DisplayName("Instant equal to now or in the past returns minimum of 1 second")
    void zeroOrNegativeWaitReturnsAtLeastOneSecond() {
        // Now (0 millis)
        final ResponseEntity<ProblemDetail> atNow = handler.handleLimitRejected(
                new DryRunLimitRejectedException(DryRunLimitDecision.inProgress(TestProblems.NOW)), request);
        assertThat(atNow.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");

        // Past (-5 seconds)
        final Instant past = TestProblems.NOW.minusSeconds(5);
        final ResponseEntity<ProblemDetail> inPast = handler.handleLimitRejected(
                new DryRunLimitRejectedException(DryRunLimitDecision.inProgress(past)), request);
        assertThat(inPast.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");
    }

    @Test
    @DisplayName("Does not leak challenge repos, job ids or counts in the body or params")
    void doesNotLeakInternalData() {
        final Instant retryAfter = TestProblems.NOW.plusSeconds(10);
        final DryRunLimitRejectedException ex = new DryRunLimitRejectedException(
                DryRunLimitDecision.rateLimited(retryAfter));

        final ResponseEntity<ProblemDetail> response = handler.handleLimitRejected(ex, request);
        final ProblemDetail body = response.getBody();

        assertThat(body.getDetail()).doesNotContain("job", "repo", "challenges", "10", "count");
        assertThat(body.getProperties()).containsOnlyKeys("code", "params", "errors", "timestamp");
        assertThat(body.getProperties().get("params")).isEqualTo(Map.of("retryAfterSeconds", 10L));
    }

    @Test
    @DisplayName("Declares RestControllerAdvice scoped to DryRunController with highest precedence")
    void adviceAnnotationsAreCorrect() {
        final RestControllerAdvice advice = DryRunExceptionHandler.class.getAnnotation(RestControllerAdvice.class);
        assertThat(advice).isNotNull();
        assertThat(advice.assignableTypes()).containsExactly(DryRunController.class);

        final Order order = DryRunExceptionHandler.class.getAnnotation(Order.class);
        assertThat(order).isNotNull();
        assertThat(order.value()).isEqualTo(org.springframework.core.Ordered.HIGHEST_PRECEDENCE);
    }
}
