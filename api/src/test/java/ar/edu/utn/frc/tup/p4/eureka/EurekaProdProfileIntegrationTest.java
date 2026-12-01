package ar.edu.utn.frc.tup.p4.eureka;

import com.netflix.discovery.EurekaClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifica que el compose local pueda usar el perfil prod sin un servidor Eureka.
 */
@SpringBootTest
@ActiveProfiles("prod")
@org.springframework.test.context.TestPropertySource(properties = {
    "app.security.oidc.expected-repository-id=1",
    "app.security.oidc.expected-repository-owner-id=1",
    "app.security.oidc.expected-repository=test/repo",
    "app.security.oidc.expected-job-workflow-ref=test/repo/.github/workflows/grade.yml@refs/heads/main",
    "app.url=http://test",
    "spring.kafka.bootstrap-servers=localhost:9092",
    "app.github.practical.enabled=true",
    "app.github.practical.gateway-url=https://gateway.test.invalid",
    "authz.service-token.url=https://gateway.test.invalid/api/users/public/auth/token",
    "authz.service-token.client-id=sandbox-test-service",
    "authz.service-token.client-secret=fake-test-secret",
    "app.github.practical.scope=test.installation-tokens"
})
class EurekaProdProfileIntegrationTest {

    @Autowired
    private Environment environment;

    @Autowired
    private ApplicationContext applicationContext;

    @DynamicPropertySource
    static void configureLocalProd(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:eureka-prod;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE");
        registry.add("spring.datasource.driver-class-name", () -> "org.h2.Driver");
        registry.add("spring.datasource.username", () -> "sa");
        registry.add("spring.datasource.password", () -> "");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.H2Dialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
        registry.add("spring.flyway.enabled", () -> "false");
        registry.add("spring.sql.init.mode", () -> "never");
        registry.add("app.outbox.relay.fixed-delay-ms", () -> "600000");
    }

    @Test
    void prodProfileDoesNotRegisterWithoutExplicitOptIn() {
        assertThat(environment.getActiveProfiles()).contains("prod");
        assertThat(environment.getProperty("eureka.client.enabled", Boolean.class)).isFalse();
        assertThat(applicationContext.getBeansOfType(EurekaClient.class)).isEmpty();
    }
}
