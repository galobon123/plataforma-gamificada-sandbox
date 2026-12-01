package ar.edu.utn.frc.tup.p4.security.agent;

import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemResponseWriter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.time.Clock;

// Spring uses the first chain whose matcher applies. The platform chain
// (security.SecurityConfig) matches any request, so this one is ordered
// before it; the reverse order fails at startup (unreachable chain).
/**
 * Security chain of the grader-agent routes (issue #220). It never reads an
 * {@code X-*} header: every agent route needs the GitHub Actions OIDC token.
 */
@Configuration
@EnableConfigurationProperties(AgentRateLimitProperties.class)
public class AgentSecurityConfig {

    /** Detail of the 401 for an agent route called without a token. */
    private static final String MISSING_TOKEN_DETAIL = "An OIDC token is required to access this resource.";

    /** Order of this chain: before the platform chain (order 2). */
    public static final int AGENT_CHAIN_ORDER = 1;

    /** Agent routes, relative to the public path published by the gateway. */
    public static final String AGENT_ROUTES = "/grading-jobs/**";

    /** Routes of one job, relative to the public path; {id} keys the rate limit. */
    public static final String JOB_ROUTES = "/grading-jobs/{" + AgentRateLimitFilter.JOB_ID_VARIABLE + "}/**";

    /** The call that claims a job, relative to the public path. */
    public static final String CLAIM_ROUTE = "/grading-jobs/{" + AgentRateLimitFilter.JOB_ID_VARIABLE + "}/manifest";

    /**
     * @param properties limit per job and window length
     * @param timeSource time source
     * @return the per-job request limiter of the agent routes (HU-3.1-T10)
     */
    @Bean
    public AgentRateLimiter agentRateLimiter(final AgentRateLimitProperties properties, final Clock timeSource) {
        return new AgentRateLimiter(properties.maxRequests(), properties.window(), timeSource);
    }

    /**
     * @param http the security configuration builder
     * @param publicPath the public path prefix published by the gateway
     * @param authenticator authenticates the Authorization header
     * @param rateLimiter counts the requests per job, after authentication
     * @param exceptionResolver turns an auth exception into the response
     * @param problemWriter answers a request without a token, as problem+json
     * @param metrics records security rejections and rate limits (issue #405)
     * @return the chain that owns the agent routes and requires the agent role
     * @throws Exception if the chain cannot be built
     */
    // HttpSecurity#build() itself declares throws Exception; this signature
    // is the standard Spring Security shape and cannot be narrowed further.
    @SuppressWarnings("PMD.SignatureDeclareThrowsException")
    @Bean
    @Order(AGENT_CHAIN_ORDER)
    public SecurityFilterChain agentSecurityFilterChain(final HttpSecurity http,
            @Value("${app.api.public-path}") final String publicPath,
            final AgentAuthenticator authenticator,
            final AgentRateLimiter rateLimiter,
            @Qualifier("handlerExceptionResolver") final HandlerExceptionResolver exceptionResolver,
            final ProblemResponseWriter problemWriter,
            final AgentSecurityMetrics metrics)
            throws Exception {
        final RequestMatcher agentRoutes = PathPatternRequestMatcher.withDefaults()
                .matcher(publicPath + AGENT_ROUTES);
        final RequestMatcher jobRoutes = PathPatternRequestMatcher.withDefaults().matcher(publicPath + JOB_ROUTES);
        // HEAD is served by the GET handler, so it claims (and consumes) too.
        final RequestMatcher claimRoute = new OrRequestMatcher(
                PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, publicPath + CLAIM_ROUTE),
                PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.HEAD, publicPath + CLAIM_ROUTE));
        http
                .securityMatcher(agentRoutes)
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .anyRequest().hasAuthority(AgentAuthenticationFilter.AGENT_AUTHORITY))
                // Before issue #287 this 401 had an empty body, the one error of
                // the API outside problem+json. Not the platform chain's entry
                // point: agent and identity-header security stay apart (R6).
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(
                        (request, response, failure) -> {
                            metrics.recordTokenRejected(AgentSecurityMetrics.CAUSE_MISSING_TOKEN);
                            problemWriter.write(response, request,
                                    HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHENTICATED, MISSING_TOKEN_DETAIL);
                        }))
                .addFilterBefore(new AgentAuthenticationFilter(authenticator, exceptionResolver, agentRoutes,
                        jobRoutes, claimRoute),
                        UsernamePasswordAuthenticationFilter.class)
                // Built here, not as a bean: a Filter bean would be registered
                // by Boot on every route, G05 included.
                .addFilterAfter(new AgentRateLimitFilter(rateLimiter, exceptionResolver, jobRoutes, metrics),
                        AgentAuthenticationFilter.class);
        return http.build();
    }
}
