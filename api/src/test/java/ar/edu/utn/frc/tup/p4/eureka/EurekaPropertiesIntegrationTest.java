package ar.edu.utn.frc.tup.p4.eureka;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Valida que la configuracion de Eureka en application.properties cumple
 * estrictamente con el contrato del skill del API Gateway:
 * - spring.application.name = sandbox-service
 * - eureka.client.register-with-eureka = true
 * - eureka.client.fetch-registry = false
 * - eureka.client.healthcheck.enabled = true
 * - eureka.instance.prefer-ip-address = true
 * - eureka.instance.initial-status = starting
 * - eureka.instance.health-check-url-path = /actuator/health/readiness
 */
@SpringBootTest
@ActiveProfiles("test")
class EurekaPropertiesIntegrationTest {

    @Autowired
    private Environment environment;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("app.outbox.relay.fixed-delay-ms", () -> "600000");
    }

    @Test
    void verifiesEurekaContractProperties() {
        assertThat(environment.getProperty("spring.application.name"))
                .isEqualTo("sandbox-service");
        assertThat(environment.getProperty("eureka.client.register-with-eureka", Boolean.class))
                .isTrue();
        assertThat(environment.getProperty("eureka.client.fetch-registry", Boolean.class))
                .isFalse();
        assertThat(environment.getProperty("eureka.client.healthcheck.enabled", Boolean.class))
                .isTrue();
        assertThat(environment.getProperty("eureka.instance.prefer-ip-address", Boolean.class))
                .isTrue();
        assertThat(environment.getProperty("eureka.instance.initial-status"))
                .isEqualTo("starting");
        assertThat(environment.getProperty("eureka.instance.health-check-url-path"))
                .isEqualTo("/actuator/health/readiness");
        assertThat(environment.getProperty("management.endpoint.health.probes.enabled", Boolean.class))
                .isTrue();
        assertThat(environment.getProperty("management.endpoint.health.group.readiness.include"))
                .contains("readinessState", "db", "profileCatalog");
    }
}
