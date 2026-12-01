package ar.edu.utn.frc.tup.p4.eureka;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.netflix.eureka.EurekaClientAutoConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Criterio de aceptacion: El perfil dev arranca sin ningun Eureka disponible.
 * Verifica que en perfil dev eureka.client.enabled es false y la aplicacion
 * inicia correctamente de forma aislada.
 */
@SpringBootTest
@ActiveProfiles("dev")
class EurekaDevProfileIntegrationTest {

    @Autowired
    private Environment environment;

    @Autowired
    private ApplicationContext applicationContext;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("app.outbox.relay.fixed-delay-ms", () -> "600000");
    }

    @Test
    void devProfileStartsWithoutEureka() {
        assertThat(environment.getActiveProfiles()).contains("dev");
        assertThat(environment.getProperty("eureka.client.enabled", Boolean.class)).isFalse();

        // EurekaClientAutoConfiguration no debe estar activo
        boolean hasEurekaClient = applicationContext.containsBean("eurekaClient");
        assertThat(hasEurekaClient).isFalse();
    }
}
