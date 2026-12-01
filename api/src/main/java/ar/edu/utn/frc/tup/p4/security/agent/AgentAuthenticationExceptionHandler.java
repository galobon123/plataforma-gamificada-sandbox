package ar.edu.utn.frc.tup.p4.security.agent;

import ar.edu.utn.frc.tup.p4.security.agent.oidc.InvalidTokenException;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.JwksUnavailableException;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.TokenExpiredException;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.UnknownKeyIdException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import ar.edu.utn.frc.tup.p4.shared.security.JobTokenAlreadyUsedException;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Locale;
import java.util.Objects;

// Ordered first on purpose: the shared GlobalExceptionHandler has an
// Exception catch-all, and Spring MVC uses the first advice with any
// matching handler. Not scoped by basePackages either: the agent filter
// resolves failures with a null handler, which a scoped advice ignores.
/**
 * Serializes the authentication failures of the agent routes as
 * {@code application/problem+json} (RFC 9457) with a stable {@code code}.
 * The responses never echo the token or the signing key identifier.
 * Increments security metrics counters tagged by cause.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AgentAuthenticationExceptionHandler {

    /** Logs why a token was rejected; the response body never says it. */
    private static final Logger LOG = LoggerFactory.getLogger(AgentAuthenticationExceptionHandler.class);

    /** Detail for an expired token. */
    private static final String TOKEN_EXPIRED_DETAIL = "The authentication token has expired.";

    /** Detail for a per-job token that already claimed its job. */
    private static final String SANDBOX_TOKEN_ALREADY_USED_DETAIL = "The authentication token was already used.";

    /** Detail for an invalid or malformed token. */
    private static final String INVALID_TOKEN_DETAIL = "The authentication token is invalid or malformed.";

    /** Detail for a token signed with an unknown key. */
    private static final String UNKNOWN_KEY_ID_DETAIL = "The authentication token references an unknown signing key.";

    /** Detail for an unreachable JWKS endpoint. */
    private static final String JWKS_UNAVAILABLE_DETAIL = "The authentication key provider is temporarily unavailable.";

    /** Detail for a job over its request limit. */
    private static final String RATE_LIMITED_DETAIL = "Too many requests for this grading job; retry later.";

    /** The dependency a JWKS failure names, per the contract's {@code params.dependency}. */
    private static final String JWKS_DEPENDENCY = "github";

    /** Builds every problem body. */
    private final ProblemFactory problems;

    /** Records security metrics for agent authentication rejections. */
    private final AgentSecurityMetrics metrics;

    /**
     * @param problemFactory builds the problem bodies
     */
    public AgentAuthenticationExceptionHandler(final ProblemFactory problemFactory) {
        this(problemFactory, new AgentSecurityMetrics(new SimpleMeterRegistry()));
    }

    /**
     * @param problemFactory builds the problem bodies
     * @param meterRegistry the meter registry for security metrics
     */
    public AgentAuthenticationExceptionHandler(final ProblemFactory problemFactory, final MeterRegistry meterRegistry) {
        this(problemFactory, new AgentSecurityMetrics(meterRegistry));
    }

    /**
     * @param problemFactory builds the problem bodies
     * @param securityMetrics records security metrics
     */
    @Autowired
    public AgentAuthenticationExceptionHandler(final ProblemFactory problemFactory,
            final AgentSecurityMetrics securityMetrics) {
        this.problems = Objects.requireNonNull(problemFactory, "problemFactory");
        this.metrics = Objects.requireNonNull(securityMetrics, "securityMetrics");
    }

    /**
     * @param ex the token expired exception
     * @param request the request that supplied the token
     * @return a problem+json response with HTTP 401
     */
    @ExceptionHandler(TokenExpiredException.class)
    public ResponseEntity<ProblemDetail> handleTokenExpired(
            final TokenExpiredException ex, final HttpServletRequest request) {
        logRejection(ErrorCode.SANDBOX_TOKEN_EXPIRED, ex, request);
        metrics.recordTokenRejected(AgentSecurityMetrics.CAUSE_EXPIRED);
        return problems.of(HttpStatus.UNAUTHORIZED, ErrorCode.SANDBOX_TOKEN_EXPIRED, TOKEN_EXPIRED_DETAIL, request)
                .response();
    }

    /**
     * @param ex the already used token exception
     * @param request the request that supplied the token
     * @return a problem+json response with HTTP 401
     */
    @ExceptionHandler(JobTokenAlreadyUsedException.class)
    public ResponseEntity<ProblemDetail> handleTokenAlreadyUsed(
            final JobTokenAlreadyUsedException ex, final HttpServletRequest request) {
        logRejection(ErrorCode.SANDBOX_TOKEN_ALREADY_USED, ex, request);
        metrics.recordTokenRejected(AgentSecurityMetrics.CAUSE_ALREADY_USED);
        return problems.of(HttpStatus.UNAUTHORIZED, ErrorCode.SANDBOX_TOKEN_ALREADY_USED,
                SANDBOX_TOKEN_ALREADY_USED_DETAIL, request)
                .response();
    }

    /**
     * @param ex the invalid token exception
     * @param request the request that supplied the token
     * @return a problem+json response with HTTP 401
     */
    @ExceptionHandler(InvalidTokenException.class)
    public ResponseEntity<ProblemDetail> handleInvalidToken(
            final InvalidTokenException ex, final HttpServletRequest request) {
        logRejection(ErrorCode.SANDBOX_INVALID_TOKEN, ex, request);
        final String cause = isRevoked(ex) ? AgentSecurityMetrics.CAUSE_REVOKED : AgentSecurityMetrics.CAUSE_INVALID;
        metrics.recordTokenRejected(cause);
        return problems.of(HttpStatus.UNAUTHORIZED, ErrorCode.SANDBOX_INVALID_TOKEN, INVALID_TOKEN_DETAIL, request)
                .response();
    }

    /**
     * @param ex the unresolved key exception
     * @param request the request that supplied the token
     * @return a problem+json response with HTTP 401 that omits the key identifier
     */
    @ExceptionHandler(UnknownKeyIdException.class)
    public ResponseEntity<ProblemDetail> handleUnknownKeyId(
            final UnknownKeyIdException ex, final HttpServletRequest request) {
        logRejection(ErrorCode.SANDBOX_UNKNOWN_KEY_ID, ex, request);
        metrics.recordTokenRejected(AgentSecurityMetrics.CAUSE_UNKNOWN_KEY);
        return problems.of(HttpStatus.UNAUTHORIZED, ErrorCode.SANDBOX_UNKNOWN_KEY_ID, UNKNOWN_KEY_ID_DETAIL, request)
                .response();
    }

    /**
     * @param ex the JWKS unavailability exception
     * @param request the request that triggered the check
     * @return a problem+json response with HTTP 503
     */
    @ExceptionHandler(JwksUnavailableException.class)
    public ResponseEntity<ProblemDetail> handleJwksUnavailable(
            final JwksUnavailableException ex, final HttpServletRequest request) {
        logRejection(ErrorCode.SERVICE_UNAVAILABLE, ex, request);
        metrics.recordTokenRejected(AgentSecurityMetrics.CAUSE_JWKS_UNAVAILABLE);
        return problems.of(HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.SERVICE_UNAVAILABLE,
                JWKS_UNAVAILABLE_DETAIL, request)
                .param("dependency", JWKS_DEPENDENCY)
                .response();
    }

    /**
     * @param ex the rate limit exception, carrying the seconds to wait
     * @param request the request over the limit
     * @return a problem+json response with HTTP 429 and {@code Retry-After}
     */
    @ExceptionHandler(AgentRateLimitedException.class)
    public ResponseEntity<ProblemDetail> handleRateLimited(
            final AgentRateLimitedException ex, final HttpServletRequest request) {
        // The job id is already in the URI; the token never reaches this log.
        LOG.warn("Agent request rate limited on {}: retry after {}s", request.getRequestURI(),
                ex.getRetryAfterSeconds());
        if (request.getAttribute(AgentRateLimitFilter.RATE_LIMITED_RECORDED_ATTR) == null) {
            metrics.recordRateLimited();
        }
        return problems.of(HttpStatus.TOO_MANY_REQUESTS, ErrorCode.RATE_LIMITED, RATE_LIMITED_DETAIL, request)
                .retryAfter(ex.getRetryAfterSeconds())
                .response();
    }

    // Only the message: the validator never puts the token in it and sanitizes
    // the claim values it quotes. Never the cause or the stack trace: a parser
    // message can quote the token payload.
    private static void logRejection(final ErrorCode code, final RuntimeException failure,
            final HttpServletRequest request) {
        LOG.warn("Agent token rejected on {}: {} ({})", request.getRequestURI(), code, failure.getMessage());
    }

    private static boolean isRevoked(final InvalidTokenException ex) {
        return ex.getMessage() != null && ex.getMessage().toLowerCase(Locale.ROOT).contains("revoked");
    }
}
