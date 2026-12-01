package ar.edu.utn.frc.tup.p4.shared.config;

import com.netflix.appinfo.HealthCheckHandler;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Configura el estado publicado a Eureka a partir del grupo de readiness.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(value = "eureka.client.enabled", havingValue = "true", matchIfMissing = true)
public class EurekaReadinessConfig {

    /**
     * Crea el handler que publica en Eureka el mismo estado que
     * {@code /actuator/health/readiness}.
     *
     * @param healthEndpoint endpoint de salud de Actuator
     * @return handler de salud para Eureka
     */
    @Bean
    @ConditionalOnProperty(value = "eureka.client.healthcheck.enabled", havingValue = "true")
    public HealthCheckHandler eurekaHealthCheckHandler(final HealthEndpoint healthEndpoint) {
        return new ReadinessEurekaHealthCheckHandler(healthEndpoint);
    }
}
