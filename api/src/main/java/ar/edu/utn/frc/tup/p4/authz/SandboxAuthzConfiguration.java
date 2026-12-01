package ar.edu.utn.frc.tup.p4.authz;

import ar.edu.utn.frc.tup.p4.security.RoleProperties;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Clock;
import java.util.Arrays;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.GenericBeanDefinition;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Host adapters that preserve Sandbox's role configuration and problem response shape. */
@Configuration
public class SandboxAuthzConfiguration {

    /** Logger for startup authorization mode diagnostics. */
    private static final Logger LOGGER = LoggerFactory.getLogger(SandboxAuthzConfiguration.class);

    /** Legacy role name used for teacher permission fallbacks. */
    private static final String TEACHER_ROLE = "teacher";
    /** Legacy role name used for platform administrator permission fallbacks. */
    private static final String ADMIN_ROLE = "admin";
    /** Bean name the starter registers its permission advisor under. */
    private static final String STARTER_ADVISOR_BEAN = "authzPermissionAdvisor";
    /** Existing Sandbox problem type for resource concealment. */
    private static final String NOT_FOUND_TYPE = "https://tpi.utn.frc/errors/not-found";
    /** Existing Sandbox problem type for authorization denial. */
    private static final String ACCESS_DENIED_TYPE = "https://tpi.utn.frc/errors/access-denied";

    /** Logs the bound authorization mode once the application starts and validates secret presence when authz or
     * the Practical token flow is active.
     * @param properties effective authorization mode
     * @param clientSecret configured client secret
     * @param practicalEnabled whether the Practical GitHub token flow, which needs service tokens, is enabled
     * @return startup logger and validator
     */
    @Bean
    ApplicationRunner sandboxAuthzModeLog(final AuthzProperties properties,
                                          @Value("${app.client-secret:}") final String clientSecret,
                                          @Value("${app.github.practical.enabled:false}")
                                          final boolean practicalEnabled) {
        return args -> {
            LOGGER.info("Effective authz mode: {}", properties.getMode());
            final boolean secretBlank = clientSecret == null || clientSecret.isBlank();
            if (secretBlank && properties.getMode() != AuthzProperties.Mode.OFF) {
                throw new IllegalStateException(
                        "app.client-secret is required when authz mode is " + properties.getMode());
            }
            if (secretBlank && practicalEnabled) {
                throw new IllegalStateException(
                        "app.client-secret is required when app.github.practical.enabled is true");
            }
        };
    }

    /**
     * Replaces the starter's eager service token provider so a missing client secret no longer aborts startup; the
     * credentials are validated, by the starter's own factory, when the first token is requested.
     * @param properties authz properties holding the service token credentials
     * @param clocks optional clock
     * @param builders optional REST client builder
     * @param meters optional meter registry
     * @return provider that builds the starter's HTTP provider on first use
     */
    @Bean
    ServiceTokenProvider sandboxServiceTokenProvider(final AuthzProperties properties,
                                                     final ObjectProvider<Clock> clocks,
                                                     final ObjectProvider<RestClient.Builder> builders,
                                                     final ObjectProvider<MeterRegistry> meters) {
        return new LazyServiceTokenProvider(
                () -> new AuthzAutoConfiguration().authzServiceTokenProvider(properties, clocks, builders, meters));
    }

    /** Provides the configured legacy role mapping to the starter.
     * @param roleProperties names for teacher and platform administrator roles
     * @return legacy role authorization backed by Sandbox role properties
     */
    @Bean
    LegacyAuthorization sandboxLegacyAuthorization(final RoleProperties roleProperties) {
        return (identity, legacyRoles) -> identity != null && !identity.excluded() && Arrays.stream(legacyRoles)
                .anyMatch(role -> hasLegacyRole(identity.roles(), role, roleProperties));
    }

    /** Swaps the starter advisor so OFF mode preserves the pre-adoption role checks.
     * @return post-processor that replaces the starter advisor definition in OFF mode
     */
    @Bean
    static BeanFactoryPostProcessor sandboxOffModeAdvisorSwap() {
        return beanFactory -> {
            if (!(beanFactory instanceof BeanDefinitionRegistry registry)
                    || !registry.containsBeanDefinition(STARTER_ADVISOR_BEAN)) {
                return;
            }
            final GenericBeanDefinition replacement = new GenericBeanDefinition();
            replacement.setBeanClass(OffModePermissionAdvisor.class);
            replacement.setAutowireMode(AbstractBeanDefinition.AUTOWIRE_CONSTRUCTOR);
            registry.removeBeanDefinition(STARTER_ADVISOR_BEAN);
            registry.registerBeanDefinition(STARTER_ADVISOR_BEAN, replacement);
        };
    }

    private boolean hasLegacyRole(final Set<String> roles, final String expected,
                                  final RoleProperties properties) {
        if (TEACHER_ROLE.equals(expected)) {
            return properties.teacher().stream().anyMatch(roles::contains);
        }
        if (ADMIN_ROLE.equals(expected)) {
            return properties.admin().stream().anyMatch(roles::contains);
        }
        return roles.contains(expected);
    }

    /** Preserves Sandbox's generic problem response fields for starter errors.
     * @param problems Sandbox problem detail factory
     * @return adapter for starter authorization errors
     */
    @Bean
    AuthzErrorResponder sandboxAuthzErrorResponder(final ProblemFactory problems) {
        return new AuthzErrorResponder() {
            @Override
            public ResponseEntity<?> notFound() {
                return response(problems.of(HttpStatus.NOT_FOUND, ErrorCode.ROUTE_NOT_FOUND,
                        "The requested resource does not exist.", currentRequest()).body(), NOT_FOUND_TYPE);
            }

            @Override
            public ResponseEntity<?> denied() {
                return response(problems.of(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN,
                        "The authenticated principal is not allowed to perform this action.", currentRequest())
                        .body(), ACCESS_DENIED_TYPE);
            }

            private HttpServletRequest currentRequest() {
                var attributes = RequestContextHolder.getRequestAttributes();
                if (!(attributes instanceof ServletRequestAttributes servlet)) {
                    throw new IllegalStateException("Authorization errors require an HTTP request");
                }
                return servlet.getRequest();
            }

            private ResponseEntity<ProblemDetail> response(final ProblemDetail problem, final String type) {
                problem.setType(URI.create(type));
                return ResponseEntity.status(problem.getStatus())
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE)
                        .body(problem);
            }
        };
    }
}
