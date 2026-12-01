package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HU-12.3-T2 (T2.4): {@code GET /executions/{id}} says which tool version and runner image the run
 * used, read from the same {@code grading_job} row as the rest of the response, against real PostgreSQL.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
class ExecutionToolVersionIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String IMAGE = "ghcr.io/test/runner@sha256:" + "a".repeat(64);
    private static final String SNAPSHOT = "{\"image\":\"" + IMAGE + "\",\"tool_version\":\"1.2.2\","
            + "\"cpus\":1.50,\"pids\":128,\"timeout_sec\":60,\"memory_mb\":512,"
            + "\"max_timeout_sec\":300,\"max_memory_mb\":1024}";
    private static final String LEGACY_IMAGE ="ghcr.io/test/legacy@sha256:" + "b".repeat(64);

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcTemplate jdbcTemplate;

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

    @Test
    @DisplayName("a snapshotted terminal run shows tool_version and the runner image, and no catalog limits")
    void snapshottedRunExposesVersionAndDigest() throws Exception {
        final UUID id = insertTerminalJob(SNAPSHOT, IMAGE);

        mockMvc.perform(get("/api/sandbox/executions/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tool_version").value("1.2.2"))
                .andExpect(jsonPath("$.runner_image_digest").value(IMAGE))
                .andExpect(jsonPath("$.cpus").doesNotExist())
                .andExpect(jsonPath("$.pids").doesNotExist())
                .andExpect(jsonPath("$.tool_snapshot").doesNotExist());
    }

    @Test
    @DisplayName("a legacy run has no tool_version but keeps the digest it froze at claim")
    void legacyRunHasNoToolVersion() throws Exception {
        final UUID id = insertTerminalJob(null, LEGACY_IMAGE);

        mockMvc.perform(get("/api/sandbox/executions/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tool_version").doesNotExist())
                .andExpect(jsonPath("$.runner_image_digest").value(LEGACY_IMAGE));
    }

    @Test
    @DisplayName("a snapshot without tool_version (catalog value null) omits the field")
    void snapshotWithoutVersionOmitsIt() throws Exception {
        final String noVersion = "{\"image\":\"" + IMAGE + "\",\"cpus\":1.50,\"pids\":128,"
                + "\"timeout_sec\":60,\"memory_mb\":512,\"max_timeout_sec\":300,\"max_memory_mb\":1024}";
        final UUID id = insertTerminalJob(noVersion, IMAGE);

        mockMvc.perform(get("/api/sandbox/executions/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tool_version").doesNotExist())
                .andExpect(jsonPath("$.runner_image_digest").value(IMAGE));
    }

    @Test
    @DisplayName("a damaged or odd tool_snapshot still shows the execution, with tool_version absent (CR2-1)")
    void damagedSnapshotNeverFailsTheRead() throws Exception {
        final String[] damaged = {
            "{\"image\":\"x\"}", "[1,2]", "\"text\"", "{\"tool_version\":5}", "{\"tool_version\":null}",
            "{\"tool_version\":\"  \"}", "{\"tool_version\":{\"a\":1}}", "{}"};
        for (final String snapshot : damaged) {
            final UUID id = insertTerminalJob(snapshot, IMAGE);

            mockMvc.perform(get("/api/sandbox/executions/{id}", id))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("INTERNAL_ERROR"))
                    .andExpect(jsonPath("$.tool_version").doesNotExist())
                    .andExpect(jsonPath("$.runner_image_digest").value(IMAGE));
        }
    }

    @Test
    @DisplayName("a long snapshot keeps its tool_version readable (the column text is not truncated)")
    void longSnapshotStillYieldsTheVersion() throws Exception {
        final String longSnapshot = "{\"image\":\"ghcr.io/" + "x".repeat(400) + "@sha256:" + "a".repeat(64)
                + "\",\"cpus\":1.50,\"pids\":128,\"timeout_sec\":60,\"memory_mb\":512,"
                + "\"max_timeout_sec\":300,\"max_memory_mb\":1024,\"tool_version\":\"1.2.2\"}";
        final UUID id = insertTerminalJob(longSnapshot, IMAGE);

        mockMvc.perform(get("/api/sandbox/executions/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tool_version").value("1.2.2"));
    }

    @Test
    @DisplayName("a legacy run that never froze an image has neither field")
    void legacyRunWithoutImageHasNeither() throws Exception {
        final UUID id = insertTerminalJob(null, null);

        mockMvc.perform(get("/api/sandbox/executions/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tool_version").doesNotExist())
                .andExpect(jsonPath("$.runner_image_digest").doesNotExist());
    }

    @Test
    @DisplayName("a run still queued shows neither field, like the other run metadata")
    void queuedRunHasNeitherField() throws Exception {
        final UUID id = insertJob("PENDING", SNAPSHOT, IMAGE);

        mockMvc.perform(get("/api/sandbox/executions/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.tool_version").doesNotExist())
                .andExpect(jsonPath("$.runner_image_digest").doesNotExist());
    }

    @Test
    @DisplayName("a historical execution without a job has neither field")
    void executionWithoutJobHasNeitherField() throws Exception {
        final UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, "
                + "status) VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', 'student-1', 'course-1', ?, 'COMPLETED')",
                id, "key-" + id);

        mockMvc.perform(get("/api/sandbox/executions/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tool_version").doesNotExist())
                .andExpect(jsonPath("$.runner_image_digest").doesNotExist());
    }

    private UUID insertTerminalJob(final String snapshot, final String runnerImage) {
        return insertJob("INFRA_FAILED", snapshot, runnerImage);
    }

    private UUID insertJob(final String state, final String snapshot, final String runnerImage) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, pipeline_target_id, "
                        + "tool_snapshot, runner_image) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', ?, 1, ?::jsonb, ?)",
                executionId, "attempt-" + executionId, SHA, SHA, state, snapshot, runnerImage);
        return executionId;
    }
}
