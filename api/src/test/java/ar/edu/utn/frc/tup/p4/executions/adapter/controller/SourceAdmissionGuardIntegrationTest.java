package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.ExecutionEntity;
import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Punto 7 de la issue #214: tests de integracion E2E de
 * {@code SourceAdmissionGuard} por el camino {@code source}: 422 perfil no
 * soportado, 429 tope por alumno y 429 cola llena con {@code Retry-After}.
 */
@SpringBootTest
class SourceAdmissionGuardIntegrationTest extends AbstractPostgresTest {

    private static final String ENDPOINT = "/api/sandbox/executions";

    private static final String PROFILE_ID = "java21-junit";

    private static final String COURSE_ID = "course-1";

    private static final String SHA_40 = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    @DynamicPropertySource
    static void configureProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.flyway.user", postgres::getUsername);
        registry.add("spring.flyway.password", postgres::getPassword);
        registry.add("app.execution.student-limit", () -> "3");
        registry.add("app.execution.student-limit-retry-after-seconds", () -> "60");
        // Cola en 1: cualquier fila QUEUED la satura (mismo criterio que antes
        // QueueFullRejectionIntegrationTest, retirado con el camino files).
        registry.add("app.execution.max-queue-depth", () -> "1");
        registry.add("app.execution.queue-full-retry-after-seconds", () -> "45");
    }

    @BeforeAll
    static void runMigrations() {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .cleanDisabled(false)
                .load()
                .migrate();
    }

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .defaultRequest(TestServiceIdentity.withServiceIdentity(post("/")))
                .build();
    }

    @AfterEach
    void cleanUp() {
        // El camino source inserta grading_job y el outbox referencía
        // executions: se borran antes que executions por sus FKs.
        jdbcTemplate.update("DELETE FROM execution_files");
        jdbcTemplate.update("DELETE FROM outbox_messages");
        jdbcTemplate.update("DELETE FROM grading_job");
        jdbcTemplate.update("DELETE FROM executions");
    }

    /**
     * Un perfil fuera del catalogo activo (incluyendo el antiguo java21-pmd)
     * se rechaza con 422 SANDBOX_UNSUPPORTED_LANGUAGE antes de persistir nada
     * en el camino source.
     */
    @Test
    void rejectsAnUnsupportedProfileWith422WhenSourceIsUsed() throws Exception {
        final String studentId = "s-src-profile-" + shortUuid();

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-src-profile:" + shortUuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sourceBody("python-fake", studentId, "att-profile")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_UNSUPPORTED_LANGUAGE"))
                .andExpect(jsonPath("$.params.profileId").value("python-fake"));

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-src-pmd:" + shortUuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sourceBody("java21-pmd", studentId, "att-pmd")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_UNSUPPORTED_LANGUAGE"))
                .andExpect(jsonPath("$.params.profileId").value("java21-pmd"));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * El alumno ya tiene 3 ejecuciones en vuelo (tope por defecto); un cuarto
     * POST por source se rechaza con 429 SANDBOX_STUDENT_LIMIT_EXCEEDED sin persistir.
     */
    @Test
    void rejectsWith429WhenTheStudentIsAtItsInFlightLimit() throws Exception {
        final String studentId = "s-src-limit-" + shortUuid();
        insertQueuedExecutionsForStudent(studentId, 3);
        assertEquals(3, countQueuedExecutions());

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-src-limit:" + shortUuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sourceBody(PROFILE_ID, studentId, "att-limit")))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_STUDENT_LIMIT_EXCEEDED"))
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(jsonPath("$.params.retryAfterSeconds").value(60))
                .andExpect(jsonPath("$.params.in_flight").value(3))
                .andExpect(jsonPath("$.params.limit").value(3));

        assertEquals(3, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    /**
     * Cola llena (tope 1) por una fila QUEUED de otro alumno: el camino source
     * responde 429 SANDBOX_QUEUE_FULL con el header Retry-After, sin persistir.
     */
    @Test
    void rejectsWith429AndRetryAfterWhenTheQueueIsFull() throws Exception {
        insertQueuedExecutionsForStudent("s-src-queue-seed", 1);
        assertEquals(1, countQueuedExecutions());

        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-src-queue:" + shortUuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sourceBody(PROFILE_ID, "s-src-queue", "att-queue")))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_QUEUE_FULL"))
                .andExpect(header().string("Retry-After", "45"))
                .andExpect(jsonPath("$.params.retryAfterSeconds").value(45));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, "s-src-queue"));
    }

    /**
     * Issue #214 (pt. 3): con la cola llena (tope 1), re-subir un par ya
     * aceptado con clave nueva devuelve 202 con la ejecución original: el
     * replay por par corre antes del guard de cola, que solo frena pares
     * nuevos.
     */
    @Test
    void replaysAnExistingPairWithANewKeyWhenTheQueueIsFull() throws Exception {
        final String studentId = "s-src-pt3-" + shortUuid();
        final String attemptId = "att-pt3-" + shortUuid();

        final String firstResponse = mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-src-pt3-1:" + shortUuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sourceBody(PROFILE_ID, studentId, attemptId)))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        final String executionId = objectMapper.readTree(firstResponse).get("execution_id").asText();

        // La cola quedó llena con la fila QUEUED recién creada; el replay del
        // mismo par no debe tocar SANDBOX_QUEUE_FULL.
        mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-src-pt3-2:" + shortUuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sourceBody(PROFILE_ID, studentId, attemptId)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.execution_id").value(executionId))
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.queue_position").doesNotExist());

        assertEquals(1, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
        assertEquals(1, countGradingJobs(executionId));
    }

    /**
     * Sin topes cruzados el guard deja pasar la entrega source (202 QUEUED)
     * y se inserta el grading_job en PENDING.
     */
    @Test
    void acceptsSourceRequestAndCreatesPendingGradingJobWhenNoCapIsCrossed() throws Exception {
        final String studentId = "s-src-ok-" + shortUuid();

        final String response = mockMvc.perform(post(ENDPOINT)
                        .header("Idempotency-Key", "sub-src-ok:" + shortUuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sourceBody(PROFILE_ID, studentId, "att-ok")))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.queue_position").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        final String executionId = objectMapper.readTree(response).get("execution_id").asText();
        assertEquals(1, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
        assertEquals(1, countGradingJobs(executionId));
        assertEquals("PENDING", getGradingJobState(executionId));
    }

    private static String sourceBody(final String profileId, final String studentId, final String attemptId) {
        return "{"
                + "\"profile_id\":\"" + profileId + "\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"" + COURSE_ID + "\","
                + "\"attempt_id\":\"" + attemptId + "\","
                + "\"source\":{\"repo\":\"tpi-org/student-1\",\"sha\":\"" + SHA_40 + "\"},"
                + "\"tests\":{\"repo\":\"tpi-org/private-tests\",\"sha\":\"" + SHA_40 + "\",\"path\":\"challenges/ej1\"}"
                + "}";
    }

    private void insertQueuedExecutionsForStudent(final String studentId, final int count) {
        for (int i = 0; i < count; i++) {
            final Execution execution = Execution.createForSource(
                "source-guard-seed-" + studentId + ":" + i,
                PROFILE_ID,
                studentId,
                COURSE_ID,
                TestOrganizationIds.ORGANIZATION_ID,
                "seed-fingerprint-" + i
        );
            final ExecutionEntity entity = ExecutionEntity.fromDomain(execution);
            jdbcTemplate.update(
                    "INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, "
                            + "request_fingerprint, status) VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, ?, ?, ?, ?, ?)",
                    entity.getId(), entity.getProfileId(), entity.getStudentId(), entity.getCourseId(),
                    entity.getIdempotencyKey(), entity.getRequestFingerprint(), entity.getStatus());
            jdbcTemplate.update(
                    "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                            + "tests_repo, tests_sha, tests_path, profile_id, state, pipeline_target_id) "
                            + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'tpi-org/student-1', ?, 'tpi-org/tests', ?, 'challenges/ej1', "
                            + "'java21-junit', 'PENDING', 1)",
                    entity.getId(), "seed-attempt-" + studentId + "-" + i,
                    String.format("%040d", i + 1), SHA_40);
        }
    }

    private int countGradingJobs(final String executionId) {
        final Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_job WHERE execution_id = CAST(? AS uuid)", Integer.class, executionId);
        return count == null ? 0 : count;
    }

    private String getGradingJobState(final String executionId) {
        return jdbcTemplate.queryForObject(
                "SELECT state FROM grading_job WHERE execution_id = CAST(? AS uuid)", String.class, executionId);
    }

    private int countQueuedExecutions() {
        final Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM executions WHERE status = 'QUEUED'", Integer.class);
        return count == null ? 0 : count;
    }

    private static String shortUuid() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}