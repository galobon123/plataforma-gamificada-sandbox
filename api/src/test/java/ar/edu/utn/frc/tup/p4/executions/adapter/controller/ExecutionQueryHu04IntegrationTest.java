package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.ExecutionEntity;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.SpringDataExecutionRepository;
import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionIdentity;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.boot.test.context.TestConfiguration;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prueba T-04-06 los tres escenarios BDD de HU-04 (Taiga #1337) contra
 * Postgres real, tal como pide {@code doc-sandbox/arquitectura/01-contexto.md}
 * §4: "Testcontainers levanta PostgreSQL... en los tests de integración de la
 * api". Los tests H2 existentes ({@code GetExecutionQueryTest},
 * {@code ExecutionControllerTest}) cubren variantes rápidas a nivel
 * unitario/slice y se dejan intactos; esta clase agrega la cobertura de
 * integración real que el enunciado exige explícitamente, con el escenario
 * {@code RUNNING} nombrado en concreto (los tests H2 solo ejercitan
 * {@code QUEUED}).
 *
 * <p>Igual que en {@code ExecutionApplicationServiceIntegrationTest}, Flyway
 * no autoarranca hoy ({@code spring-boot-autoconfigure} no trae su
 * autoconfiguración), así que se migra a mano contra el contenedor antes de
 * levantar el contexto (gap conocido, no se toca acá).</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(ExecutionQueryHu04IntegrationTest.FixedClockConfiguration.class)
class ExecutionQueryHu04IntegrationTest extends AbstractPostgresMigrationTest {

    private static final UUID REQUEST_ORGANIZATION = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID RESOURCE_ORGANIZATION = UUID.fromString("22222222-2222-4222-8222-222222222222");

    @TestConfiguration
    static class FixedClockConfiguration {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(Instant.parse("2026-10-21T00:00:00Z"), ZoneOffset.UTC);
        }
    }

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private SpringDataExecutionRepository springDataRepository;

    private MockMvc mockMvc;

    @DynamicPropertySource
    static void datasourceProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .defaultRequest(TestServiceIdentity.withServiceIdentity(get("/")))
                .build();
    }

    /**
     * Escenario 1 (CA2): una ejecución en RUNNING responde 200 con el estado
     * explícito y sin resultado final. Los tests H2 solo cubren QUEUED; acá
     * se ejercita RUNNING en concreto, tal como lo nombra el enunciado.
     */
    @Test
    void getReturnsRunningExecutionWithoutResult() throws Exception {
        final ExecutionEntity entity = save("submission-hu04-running:1", ExecutionStatus.RUNNING,
                null, null, null, null);

        mockMvc.perform(get("/api/sandbox/executions/{id}", entity.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.result").doesNotExist());
    }

    /**
     * Escenario 2 (CA4): un executionId inexistente responde 404 con el
     * formato application/problem+json y el código SANDBOX_EXECUTION_NOT_FOUND.
     */
    @Test
    void getRespondsNotFoundForAnUnknownExecutionId() throws Exception {
        final UUID unknown = UUID.randomUUID();
        mockMvc.perform(get("/api/sandbox/executions/{id}", unknown))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_EXECUTION_NOT_FOUND"))
                .andExpect(jsonPath("$.params.executionId").value(unknown.toString()));
    }

    @Test
    void hidesAnotherOrganizationsExecutionWithTheSameNotFoundBody() throws Exception {
        final ExecutionEntity hidden = save("submission-hu04-hidden:1", ExecutionStatus.QUEUED,
                null, null, null, null, RESOURCE_ORGANIZATION);
        final String path = "/api/sandbox/executions/" + hidden.getId();

        final String crossOrganizationBody = mockMvc.perform(get(path)
                        .header("X-Organization-Id", REQUEST_ORGANIZATION.toString()))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();

        springDataRepository.deleteById(hidden.getId());
        final String missingBody = mockMvc.perform(get(path)
                        .header("X-Organization-Id", REQUEST_ORGANIZATION.toString()))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();

        assertThat(crossOrganizationBody).isEqualTo(missingBody);
    }

    /**
     * Escenario 3 (CA1, CA3): una ejecución COMPLETED responde 200 con el
     * resultado crudo disponible (stdout, stderr, exitCode, reports). Desde
     * T-08-06 (commit {@code 94e7fe8}), {@code RawResultResponse.from} lee de
     * verdad la columna {@code reports} vía {@code ReportsColumn.read(...)},
     * que exige un JSON válido con forma {@code [{"name","content"}]} —
     * antes de ese cambio este test insertaba el placeholder no-JSON
     * {@code "some-report-content"} y asumía una lista vacía, lo que pasó a
     * romper con {@code 500 IllegalStateException} en vez de reflejar el
     * comportamiento real (encontrado y corregido durante T-01-13).
     */
    @Test
    void getReturnsCompletedExecutionWithRawResult() throws Exception {
        final ExecutionEntity entity = save("submission-hu04-completed:1", ExecutionStatus.COMPLETED,
                "hello world", "warning: unused import",
                "[{\"name\":\"report.txt\",\"content\":\"aGVsbG8=\"}]", 0);

        mockMvc.perform(get("/api/sandbox/executions/{id}", entity.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.result").exists())
                .andExpect(jsonPath("$.result.stdout").value("hello world"))
                .andExpect(jsonPath("$.result.stderr").value("warning: unused import"))
                .andExpect(jsonPath("$.result.exit_code").value(0))
                .andExpect(jsonPath("$.result.reports[0].name").value("report.txt"))
                .andExpect(jsonPath("$.result.reports[0].content").value("aGVsbG8="));
    }

    private ExecutionEntity save(final String idempotencyKey, final ExecutionStatus status,
                                  final String stdout, final String stderr,
                                  final String reports, final Integer exitCode) {
        return save(idempotencyKey, status, stdout, stderr, reports, exitCode,
                TestOrganizationIds.ORGANIZATION_ID);
    }

    private ExecutionEntity save(final String idempotencyKey, final ExecutionStatus status,
                                  final String stdout, final String stderr, final String reports,
                                  final Integer exitCode, final UUID organizationId) {
        final Execution execution = Execution.createForSource(new ExecutionIdentity(idempotencyKey, "java21-junit",
                "student-1", "course-1", organizationId, null, null), "fingerprint");
        final ExecutionEntity entity = ExecutionEntity.fromDomain(execution);
        entity.setStatus(status.name());
        entity.setStdout(stdout);
        entity.setStderr(stderr);
        entity.setReports(reports);
        entity.setToolExitCode(exitCode);
        return springDataRepository.save(entity);
    }
}
