package ar.edu.utn.frc.tup.p4.security.agent;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.io.IOException;
import java.util.Objects;

// Runs after AgentAuthenticationFilter on purpose: only an authenticated agent
// is counted, so a request with no token or a forged one (already a 401) can
// never use up the quota of a real job.
/**
 * Request limit per grading job on the agent routes (HU-3.1-T10). The key is
 * the {@code {id}} of the route. A non-numeric id is not counted and goes on,
 * so the controller answers it as it does today.
 */
public final class AgentRateLimitFilter extends OncePerRequestFilter {

    /** Name of the job id variable in the route pattern. */
    public static final String JOB_ID_VARIABLE = "id";

    /** Request attribute marking that this rejection was already counted in the rate-limited metric. */
    public static final String RATE_LIMITED_RECORDED_ATTR = "ar.edu.utn.frc.tup.p4.security.agent.rateLimitedRecorded";

    /** Counts the requests per job. */
    private final AgentRateLimiter limiter;

    /** Turns the rejection into the HTTP response. */
    private final HandlerExceptionResolver exceptionResolver;

    /** Matches the job routes and exposes the {@code {id}} variable. */
    private final RequestMatcher jobRoutes;

    /** Records security metrics for rate limiting. */
    private final AgentSecurityMetrics metrics;

    /**
     * @param rateLimiter counts the requests per job
     * @param resolver turns the rejection into the HTTP response
     * @param routes matches the job routes; must declare an {@code {id}} variable
     */
    public AgentRateLimitFilter(final AgentRateLimiter rateLimiter, final HandlerExceptionResolver resolver,
            final RequestMatcher routes) {
        this(rateLimiter, resolver, routes, new AgentSecurityMetrics(new SimpleMeterRegistry()));
    }

    /**
     * @param rateLimiter counts the requests per job
     * @param resolver turns the rejection into the HTTP response
     * @param routes matches the job routes; must declare an {@code {id}} variable
     * @param meterRegistry the meter registry for security metrics
     */
    public AgentRateLimitFilter(final AgentRateLimiter rateLimiter, final HandlerExceptionResolver resolver,
            final RequestMatcher routes, final MeterRegistry meterRegistry) {
        this(rateLimiter, resolver, routes, new AgentSecurityMetrics(meterRegistry));
    }

    /**
     * @param rateLimiter counts the requests per job
     * @param resolver turns the rejection into the HTTP response
     * @param routes matches the job routes; must declare an {@code {id}} variable
     * @param securityMetrics records rate-limited security metrics
     */
    public AgentRateLimitFilter(final AgentRateLimiter rateLimiter, final HandlerExceptionResolver resolver,
            final RequestMatcher routes, final AgentSecurityMetrics securityMetrics) {
        super();
        this.limiter = Objects.requireNonNull(rateLimiter, "rateLimiter");
        this.exceptionResolver = Objects.requireNonNull(resolver, "resolver");
        this.jobRoutes = Objects.requireNonNull(routes, "routes");
        this.metrics = Objects.requireNonNull(securityMetrics, "securityMetrics");
    }

    @Override
    protected boolean shouldNotFilter(final HttpServletRequest request) {
        return !jobRoutes.matches(request);
    }

    @Override
    protected void doFilterInternal(final HttpServletRequest request, final HttpServletResponse response,
            final FilterChain chain) throws ServletException, IOException {
        final Long jobId = jobIdOf(request);
        if (jobId == null || !isAuthenticatedAgent()) {
            chain.doFilter(request, response);
            return;
        }
        final AgentRateLimiter.Decision decision = limiter.tryAcquire(jobId);
        if (decision.allowed()) {
            chain.doFilter(request, response);
            return;
        }
        metrics.recordRateLimited();
        request.setAttribute(RATE_LIMITED_RECORDED_ATTR, Boolean.TRUE);
        reject(request, response, new AgentRateLimitedException(decision.retryAfterSeconds()));
    }

    private Long jobIdOf(final HttpServletRequest request) {
        final String raw = jobRoutes.matcher(request).getVariables().get(JOB_ID_VARIABLE);
        if (raw == null) {
            return null;
        }
        try {
            return Long.valueOf(raw);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static boolean isAuthenticatedAgent() {
        final Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(AgentAuthenticationFilter.AGENT_AUTHORITY::equals);
    }

    private void reject(final HttpServletRequest request, final HttpServletResponse response,
            final AgentRateLimitedException rejection) {
        if (exceptionResolver.resolveException(request, response, null, rejection) == null) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(rejection.getRetryAfterSeconds()));
        }
    }
}
