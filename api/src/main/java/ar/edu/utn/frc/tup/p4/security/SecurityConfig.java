package ar.edu.utn.frc.tup.p4.security;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Platform chain: authorizes requests solely from the identity headers the
 * gateway injects (issue #108). Only the public ping, the probes and Swagger
 * are anonymous; any other public route is denied until opened here. It runs
 * after the agent chain of security.agent, which owns the agent routes (#220).
 */
@Configuration
@EnableMethodSecurity
@EnableConfigurationProperties(RoleProperties.class)
public class SecurityConfig {

    /** Order of this chain: after the agent chain (order 1). */
    public static final int PLATFORM_CHAIN_ORDER = 2;

    /** Builds the Authentication from the gateway's identity headers. */
    private final IdentityHeaderAuthenticationFilter identityHeaderAuthenticationFilter;
    /** Answers an unauthenticated request as problem+json. */
    private final ProblemDetailAuthenticationEntryPoint authenticationEntryPoint;
    /** Answers an unauthorized request as problem+json. */
    private final ProblemDetailAccessDeniedHandler accessDeniedHandler;

    /**
     * @param headerFilter builds the Authentication from identity headers
     * @param entryPoint answers an unauthenticated request as problem+json
     * @param deniedHandler answers an unauthorized request as problem+json
     */
    public SecurityConfig(final IdentityHeaderAuthenticationFilter headerFilter,
            final ProblemDetailAuthenticationEntryPoint entryPoint,
            final ProblemDetailAccessDeniedHandler deniedHandler) {
        this.identityHeaderAuthenticationFilter = headerFilter;
        this.authenticationEntryPoint = entryPoint;
        this.accessDeniedHandler = deniedHandler;
    }

    /**
     * @param http the security configuration builder
     * @param publicPath the API's own anonymous-friendly path prefix
     * @return the filter chain enforcing identity-header authorization
     * @throws Exception if the chain cannot be built
     */
    // HttpSecurity#build() itself declares throws Exception; this signature
    // is the standard Spring Security shape and cannot be narrowed further.
    @SuppressWarnings("PMD.SignatureDeclareThrowsException")
    @Bean
    @Order(PLATFORM_CHAIN_ORDER)
    public SecurityFilterChain securityFilterChain(final HttpSecurity http,
            @Value("${app.api.public-path}") final String publicPath) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // A sendError or a firewall rejection re-dispatches to /error,
                        // which only this chain matches; being stateless, the original
                        // authentication is gone there, so without this the real status
                        // is masked as 401 (issue #225). A direct GET /error is a
                        // REQUEST dispatch and still needs authentication.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(publicPath + "/ping").permitAll()
                        .requestMatchers(publicPath + "/**").denyAll()
                        .requestMatchers("/actuator/**").permitAll()
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .addFilterBefore(identityHeaderAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    // As a @Component filter, Spring Boot would also register it for every
    // request at servlet level, after the agent chain, where it would replace
    // the CI run's identity with the X-* headers (issue #220).
    /**
     * Keeps the identity-header filter inside the platform chain only.
     *
     * @return a disabled servlet registration of the identity-header filter
     */
    @Bean
    public FilterRegistrationBean<IdentityHeaderAuthenticationFilter> identityHeaderFilterServletRegistration() {
        final FilterRegistrationBean<IdentityHeaderAuthenticationFilter> registration =
                new FilterRegistrationBean<>(identityHeaderAuthenticationFilter);
        registration.setEnabled(false);
        return registration;
    }
}
