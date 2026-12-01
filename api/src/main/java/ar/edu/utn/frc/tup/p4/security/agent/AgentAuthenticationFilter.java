package ar.edu.utn.frc.tup.p4.security.agent;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.io.IOException;
import java.util.List;

/**
 * Authenticates the agent routes with the {@link AgentAuthenticator}.
 * Without {@code Authorization} the request goes on unauthenticated and the
 * chain answers 401. An invalid token is answered by the module's exception
 * handler (same problem+json everywhere); if no handler maps the failure the
 * answer is 500, never a silent 200. Paths outside the routes (ping, actuator)
 * are not touched, so a stray Bearer never closes the ping.
 */
public final class AgentAuthenticationFilter extends OncePerRequestFilter {

    /** Authority granted to an authenticated agent. */
    public static final String AGENT_AUTHORITY = "ROLE_AGENT";

    /** Authenticates the header. */
    private final AgentAuthenticator authenticator;

    /** Turns an authentication exception into the HTTP response. */
    private final HandlerExceptionResolver exceptionResolver;

    /** The requests this filter authenticates; shared with the authorization rules. */
    private final RequestMatcher agentRoutes;

    /** Matches the job routes and exposes the {@code {id}} variable. */
    private final RequestMatcher jobRoutes;

    /** Matches the call that claims a job. */
    private final RequestMatcher claimRoute;

    /**
     * Filter that does not tell the authenticator which job is called.
     *
     * @param agentAuthenticator authenticates the header
     * @param resolver turns an authentication exception into the HTTP response
     * @param routes matches the requests this filter authenticates
     */
    public AgentAuthenticationFilter(final AgentAuthenticator agentAuthenticator,
            final HandlerExceptionResolver resolver, final RequestMatcher routes) {
        this(agentAuthenticator, resolver, routes, request -> false, request -> false);
    }

    /**
     * @param agentAuthenticator authenticates the header
     * @param resolver turns an authentication exception into the HTTP response
     * @param routes matches the requests this filter authenticates
     * @param jobPattern matches the job routes; must declare an {@code {id}} variable
     * @param claimPattern matches the call that claims a job
     */
    public AgentAuthenticationFilter(final AgentAuthenticator agentAuthenticator,
            final HandlerExceptionResolver resolver, final RequestMatcher routes,
            final RequestMatcher jobPattern, final RequestMatcher claimPattern) {
        super();
        this.authenticator = agentAuthenticator;
        this.exceptionResolver = resolver;
        this.agentRoutes = routes;
        this.jobRoutes = jobPattern;
        this.claimRoute = claimPattern;
    }

    @Override
    protected boolean shouldNotFilter(final HttpServletRequest request) {
        return !agentRoutes.matches(request);
    }

    @Override
    protected void doFilterInternal(final HttpServletRequest request, final HttpServletResponse response,
            final FilterChain chain) throws ServletException, IOException {
        final String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && !header.isBlank()) {
            try {
                final AgentIdentity identity = authenticator.authenticate(header, callOf(request));
                SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                        identity, null, List.of(new SimpleGrantedAuthority(AGENT_AUTHORITY))));
            } catch (RuntimeException ex) {
                SecurityContextHolder.clearContext();
                reject(request, response, ex);
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private AgentCall callOf(final HttpServletRequest request) {
        return new AgentCall(jobIdOf(request), claimRoute.matches(request));
    }

    private Long jobIdOf(final HttpServletRequest request) {
        final String raw = jobRoutes.matcher(request).getVariables().get(AgentRateLimitFilter.JOB_ID_VARIABLE);
        if (raw == null) {
            return null;
        }
        try {
            return Long.valueOf(raw);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private void reject(final HttpServletRequest request, final HttpServletResponse response,
            final RuntimeException failure) {
        if (exceptionResolver.resolveException(request, response, null, failure) == null) {
            logger.error("Unmapped failure while authenticating the agent", failure);
            response.setStatus(HttpStatus.INTERNAL_SERVER_ERROR.value());
        }
    }
}
