package ar.edu.utn.frc.tup.p4.executions.adapter;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Prueba T-09-04 de la matriz de comportamiento de HU-09: el chequeo de
 * salud distingue "saturado" de "roto". El escenario CA4 (T-09-05, broker de
 * trabajo caído) se retiró junto con RabbitMQ (issue 205).
 *
 * <p>CA3 (T-09-04): con la base de datos inaccesible, {@code readiness}
 * pasa a DOWN con 503 mientras {@code liveness} sigue en UP: el proceso
 * está vivo, pero el servicio no puede aceptar trabajo nuevo de forma
 * confiable.</p>
 *
 * <p>La definicion de los grupos de salud no se replica: llega del
 * application.properties principal (readiness = readinessState + db, el
 * Kafka deliberadamente afuera: saturado no es roto). Desde el arreglo
 * del shadowing, los tests cargan la configuracion real del modulo y el
 * perfil test solo agrega los deltas de H2.</p>
 *
 * <p>Corre con Testcontainers (Postgres 15 + Flyway a mano, patrón de los
 * otros tests de integración) porque el JSONB de V2 no corre en H2. CA3
 * mata el contenedor de Postgres para el resto de la clase.</p>
 */
@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ReadinessBehaviorIntegrationTest {

    /** Own container: CA3 stops it, so it cannot be the one shared by the other classes. */
    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
            AbstractPostgresMigrationTest.IMAGE);

    @BeforeAll
    static void prepareSchema() {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load()
                .migrate();
    }

    @Autowired
    private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @DynamicPropertySource
    static void serviceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        // CA3: que el chequeo de BD falle en ~1 s y no en el default de Hikari (30 s).
        registry.add("spring.datasource.hikari.connection-timeout", () -> "1000");
        // Relay silenciado: que no ensucie el test con reintentos contra la base caída.
        registry.add("app.outbox.relay.fixed-delay-ms", () -> "600000");
    }

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext).build();
    }

    @Test
    @Order(1)
    void readinessReportsDownWith503WhileLivenessStaysUpWhenTheDatabaseIsInaccessible() throws Exception {
        postgres.stop();

        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DOWN"));
        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
