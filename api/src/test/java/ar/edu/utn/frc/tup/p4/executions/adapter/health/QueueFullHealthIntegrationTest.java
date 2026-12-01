package ar.edu.utn.frc.tup.p4.executions.adapter.health;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.ExecutionEntity;
import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import ar.edu.utn.frc.tup.p4.executions.domain.port.QueueDepthPolicy;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CA2 de HU-09 (T-09-06, Taiga #1403): una cola llena es saturación,
 * no rotura. Con el tope de profundidad cruzado (Given verificado
 * contra la política real), liveness y readiness siguen en UP: la
 * saturación se responde con 429/Retry-After (HU-05), no apagando
 * la sonda.
 *
 * <p>Corre con Testcontainers (Postgres 15 + Flyway a mano, patrón
 * de {@code StudentExecutionLimitPolicyImplIntegrationTest}) porque
 * el JSONB de V2 no corre en H2. Deliberadamente NO hay indicador de
 * profundidad de cola: una query al DB por scrape sería un modo de
 * falla nuevo, justo lo que CA2 evita.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class QueueFullHealthIntegrationTest extends AbstractPostgresMigrationTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private QueueDepthPolicy queueDepthPolicy;

    private MockMvc mockMvc;

    @DynamicPropertySource
    static void serviceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        // Tope 1: una sola ejecución en QUEUED basta para saturar.
        registry.add("app.execution.max-queue-depth", () -> "1");
        // Relay silenciado: que no ensucie el test con reintentos.
        registry.add("app.outbox.relay.fixed-delay-ms", () -> "600000");
    }

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext).build();
    }

    @Test
    void healthStaysUpWhenTheQueueIsFull() throws Exception {
        insertQueuedExecution();

        // Given explícito: con tope 1, la fila en QUEUED satura la cola.
        assertThat(queueDepthPolicy.isUnderLimit()).isFalse();

        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.db.status").value("UP"))
                .andExpect(jsonPath("$.components.profileCatalog.status").value("UP"));
    }

    private void insertQueuedExecution() {
        Execution execution = Execution.createForSource(
                "queue-full-ca2:1",
                "java21-junit",
                "student-ca2",
                "course-1",
                TestOrganizationIds.ORGANIZATION_ID,
                "fingerprint"
        );
        ExecutionEntity entity = ExecutionEntity.fromDomain(execution);
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, status) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, ?, ?, ?, ?)",
                entity.getId(), entity.getProfileId(), entity.getStudentId(), entity.getCourseId(),
                entity.getIdempotencyKey(), entity.getStatus());
    }
}
