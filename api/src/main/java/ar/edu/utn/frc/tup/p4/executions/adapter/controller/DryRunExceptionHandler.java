package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.DryRunLimitRejectedException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Maps challenge dry-run limit rejections to HTTP 429 problem responses
 * (HU-9.4-T2).
 */
@RestControllerAdvice(assignableTypes = DryRunController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class DryRunExceptionHandler {

    /** Milliseconds in one whole second. */
    private static final long MILLIS_PER_SECOND = 1000L;

    /** Detail message returned when the challenge window limit is reached. */
    private static final String RATE_LIMITED_DETAIL =
            "Hourly dry-run limit reached; try again later.";

    /** Detail message returned when another dry-run is already in flight. */
    private static final String IN_PROGRESS_DETAIL =
            "A dry-run is already in progress; try again later.";

    /** Factory used to build RFC 9457 problem responses. */
    private final ProblemFactory problems;

    /** Time source used to compute relative retry delays. */
    private final Clock clock;

    /**
     * @param problemFactory builds RFC 9457 problem responses
     * @param timeSource application clock for relative time calculations
     */
    public DryRunExceptionHandler(final ProblemFactory problemFactory, final Clock timeSource) {
        this.problems = problemFactory;
        this.clock = timeSource;
    }

    /**
     * Maps a limit rejection to HTTP 429 with {@code Retry-After}.
     *
     * @param ex domain limit rejection exception
     * @param request current HTTP servlet request
     * @return 429 problem response with safe retry information
     */
    @ExceptionHandler(DryRunLimitRejectedException.class)
    public ResponseEntity<ProblemDetail> handleLimitRejected(
            final DryRunLimitRejectedException ex, final HttpServletRequest request) {
        final ErrorCode code = switch (ex.getRejectionCode()) {
            case DRY_RUN_RATE_LIMITED -> ErrorCode.SANDBOX_DRY_RUN_RATE_LIMITED;
            case DRY_RUN_IN_PROGRESS -> ErrorCode.SANDBOX_DRY_RUN_IN_PROGRESS;
        };
        final String detail = code == ErrorCode.SANDBOX_DRY_RUN_RATE_LIMITED
                ? RATE_LIMITED_DETAIL
                : IN_PROGRESS_DETAIL;
        final long retryAfterSeconds = computeRetryAfterSeconds(ex.getRetryAfter());
        return problems.of(HttpStatus.TOO_MANY_REQUESTS, code, detail, request)
                .retryAfter(retryAfterSeconds)
                .response();
    }

    private long computeRetryAfterSeconds(final Instant retryAfter) {
        final Instant now = clock.instant();
        final Duration wait = Duration.between(now, retryAfter);
        final long waitMillis = wait.isNegative() ? 0L : wait.toMillis();
        return Math.max(1L, (waitMillis + MILLIS_PER_SECOND - 1L) / MILLIS_PER_SECOND);
    }
}
