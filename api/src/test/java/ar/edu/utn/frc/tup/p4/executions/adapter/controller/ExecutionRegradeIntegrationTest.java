package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import ar.edu.utn.frc.tup.p4.grading.adapter.ReceiveGradingResult;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Issue #555 against real PostgreSQL: {@code POST /admin/executions/{id}/regrade} puts a run of an
 * {@code INTERNAL_ERROR} execution back in the queue without consuming the attempt.
 */
@SpringBootTest
class ExecutionRegradeIntegrationTest extends AbstractPostgresTest {

    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String ATTEMPT = "attempt-555";
    private static final String CODE = "$.code";
    private static final String KEY_HEADER = "Idempotency-Key";
    private static final String CONFIG = "{\"schemaVersion\":1,\"profile\":\"java21-junit\","
            + "\"suites\":[{\"id\":\"basicos\",\"name\":\"Basicos\",\"points\":100,"
            + "\"select\":{\"classes\":[\"ej4.BasicTest\"]},\"scoring\":\"proportional\"}]}";
    private static final String INFRA_ERROR = "{\"status\":\"INFRA_ERROR\",\"cause\":{\"code\":\"internal_error\"}}";
    private static final String COMPLETED_RESULT = "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"OK\"},"
            + "\"suites\":[{\"id\":\"basicos\",\"status\":\"COMPLETED\",\"discovered\":["
            + "{\"class_name\":\"ej4.BasicTest\",\"method_name\":\"a\"}]}],"
            + "\"tests\":[{\"suite\":\"basicos\",\"class_name\":\"ej4.BasicTest\","
            + "\"method_name\":\"a\",\"tags\":[],\"status\":\"PASSED\"}]}";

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
    private ReceiveGradingResult receive;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM execution_regrade");
        jdbcTemplate.update("DELETE FROM outbox_messages");
        jdbcTemplate.update("DELETE FROM grading_job");
        jdbcTemplate.update("DELETE FROM executions");
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    @DisplayName("a teacher re-runs an INTERNAL_ERROR execution: 202, QUEUED, same attempt and sha, clean job")
    void teacherRegradesAnInternalError() throws Exception {
        final UUID execution = insertFailedExecution("student-1", "COMPLETED", INFRA_ERROR);
        final Map<String, Object> before = jobOf(execution);

        mockMvc.perform(asTeacher(regrade(execution, "key-1")))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.execution_id").value(execution.toString()))
                .andExpect(jsonPath("$.status").value("QUEUED"));

        final Map<String, Object> job = jobOf(execution);
        assertThat(job).containsEntry("state", "PENDING")
                .containsEntry("regrade_count", 1)
                .containsEntry("infra_retry_count", 0)
                .containsEntry("retry_count", 0)
                .containsEntry("dispatch_retry_count", 0)
                .containsEntry("redispatch_count", 0)
                .containsEntry("result", null)
                .containsEntry("score_earned", null)
                .containsEntry("score_max", null)
                .containsEntry("claimed_run_id", null)
                .containsEntry("claimed_at", null)
                .containsEntry("run_budget_sec", null)
                .containsEntry("completed_at", null)
                .containsEntry("retention_until", null)
                .containsEntry("source_tarball", null)
                .containsEntry("tests_tarball", null)
                .containsEntry("workflow_run_id", null);
        for (final String frozen : List.of("attempt_id", "source_sha", "source_repo", "tests_repo", "tests_sha",
                "tests_path", "profile_id", "grading_config", "job_id", "execution_id")) {
            assertThat(job.get(frozen)).as(frozen).isEqualTo(before.get(frozen));
        }
        assertThat(statusOf(execution)).isEqualTo("QUEUED");
        assertThat(count("SELECT COUNT(*) FROM grading_job WHERE attempt_id LIKE '" + ATTEMPT + "%'")).isEqualTo(1);
    }

    @Test
    @DisplayName("an admin can re-run too")
    void adminRegrades() throws Exception {
        final UUID execution = insertFailedExecution("student-1", "COMPLETED", INFRA_ERROR);

        mockMvc.perform(asAdmin(regrade(execution, "key-admin"))).andExpect(status().isAccepted());
    }

    @Test
    @DisplayName("a service with MS and the executions scope can regrade an INTERNAL_ERROR execution")
    void serviceWithExecutionScopeRegrades() throws Exception {
        final UUID execution = insertFailedExecution("student-1", "COMPLETED", INFRA_ERROR);

        mockMvc.perform(TestServiceIdentity.withServiceIdentity(regrade(execution, "key-service")))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.execution_id").value(execution.toString()))
                .andExpect(jsonPath("$.status").value("QUEUED"));

        assertThat(statusOf(execution)).isEqualTo("QUEUED");
        assertThat(jobOf(execution)).containsEntry("regrade_count", 1);
    }

    @Test
    @DisplayName("a service without the executions scope cannot regrade, even with a ROLE_ADMIN scope")
    void serviceWithoutExecutionScopeIsForbidden() throws Exception {
        final UUID execution = insertFailedExecution("student-1", "COMPLETED", INFRA_ERROR);

        mockMvc.perform(regrade(execution, "key-service-no-scope")
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "worker-1")
                        .header("X-Service-Scopes", "MS,ROLE_ADMIN"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(CODE).value("FORBIDDEN"));

        assertThat(statusOf(execution)).isEqualTo("INTERNAL_ERROR");
        assertThat(jobOf(execution)).containsEntry("regrade_count", 0);
    }

    @Test
    @DisplayName("a job given up by the coordinator (INFRA_FAILED) can be re-run")
    void infraFailedJobCanBeRegraded() throws Exception {
        final UUID execution = insertFailedExecution("student-1", "INFRA_FAILED", null);

        mockMvc.perform(asTeacher(regrade(execution, "key-1"))).andExpect(status().isAccepted());

        assertThat(jobOf(execution)).containsEntry("state", "PENDING");
    }

    @Test
    @DisplayName("a user without role and an anonymous caller are rejected")
    void studentAndAnonymousCallersAreRejected() throws Exception {
        final UUID execution = insertFailedExecution("student-1", "COMPLETED", INFRA_ERROR);

        mockMvc.perform(regrade(execution, "k2").header("X-Principal-Type", "user")
                        .header("X-User-Id", "11111111-1111-4111-8111-111111111123").header("X-User-Roles", "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(CODE).value("FORBIDDEN"));
        mockMvc.perform(regrade(execution, "k3"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath(CODE).value("UNAUTHENTICATED"));

        assertThat(jobOf(execution)).containsEntry("state", "COMPLETED").containsEntry("regrade_count", 0);
        assertThat(statusOf(execution)).isEqualTo("INTERNAL_ERROR");
    }

    @Test
    @DisplayName("without Idempotency-Key the request is refused with 422")
    void missingKeyIsRefused() throws Exception {
        final UUID execution = insertFailedExecution("student-1", "COMPLETED", INFRA_ERROR);

        mockMvc.perform(asTeacher(post("/api/sandbox/admin/executions/{id}/regrade", execution)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath(CODE).value("SANDBOX_MISSING_IDEMPOTENCY_KEY"));
    }

    @Test
    @DisplayName("an execution that is not INTERNAL_ERROR is refused with 409 and stays as it was")
    void onlyInternalErrorIsRegradable() throws Exception {
        final UUID done = insertExecutionWithJob("student-1", "COMPLETED", "COMPLETED", COMPLETED_RESULT);
        final UUID queued = insertExecutionWithJob("student-1", "QUEUED", "PENDING", null);

        for (final UUID execution : List.of(done, queued)) {
            mockMvc.perform(asTeacher(regrade(execution, "key-" + execution)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath(CODE).value("SANDBOX_EXECUTION_NOT_REGRADABLE"));
            assertThat(jobOf(execution)).containsEntry("regrade_count", 0);
        }
        assertThat(statusOf(done)).isEqualTo("COMPLETED");
        assertThat(count("SELECT COUNT(*) FROM execution_regrade")).isZero();
    }

    @Test
    @DisplayName("an execution failed due to invalid_grading_config is rejected with 409 and custom detail")
    void nonRetryableFailureCannotBeRegraded() throws Exception {
        final UUID execution = insertFailedExecution("student-1", "INFRA_FAILED", null);
        jdbcTemplate.update("UPDATE grading_job SET failure_cause = 'invalid_grading_config' WHERE execution_id = ?",
                execution);

        mockMvc.perform(asTeacher(regrade(execution, "key-non-retryable")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE).value("SANDBOX_EXECUTION_NOT_REGRADABLE"))
                .andExpect(jsonPath("$.detail").value(
                        "The grading configuration is invalid and cannot be regraded; fix the configuration and resubmit."));

        assertThat(jobOf(execution)).containsEntry("regrade_count", 0);
    }

    @Test
    @DisplayName("a regraded execution resets failure_cause to null")
    void regradeClearsFailureCause() throws Exception {
        final UUID execution = insertFailedExecution("student-1", "INFRA_FAILED", null);
        jdbcTemplate.update("UPDATE grading_job SET failure_cause = 'download_failed' WHERE execution_id = ?",
                execution);

        mockMvc.perform(asTeacher(regrade(execution, "key-clear-cause")))
                .andExpect(status().isAccepted());

        assertThat(jobOf(execution)).containsEntry("failure_cause", null);
    }

    @Test
    @DisplayName("a malformed id, an unknown execution and a dry-run are 404")
    void unknownExecutionIsNotFound() throws Exception {
        final UUID dryRun = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                + "tests_repo, tests_sha, tests_path, profile_id, state, is_dry_run, draft_config, config_sha256, "
                + "requested_by, pipeline_target_id) VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                + "'java21-junit', 'COMPLETED', true, 'x', 'abc', 'teacher-1', 1)",
                dryRun, "dry-run-" + dryRun, SHA, SHA);

        for (final String id : List.of("not-a-uuid", UUID.randomUUID().toString(), dryRun.toString())) {
            mockMvc.perform(asTeacher(post("/api/sandbox/admin/executions/{id}/regrade", id)
                            .header(KEY_HEADER, "key-" + id)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath(CODE).value("SANDBOX_EXECUTION_NOT_FOUND"));
        }
    }

    @Test
    @DisplayName("the same Idempotency-Key replays the 202 without a second re-run; another execution conflicts")
    void idempotencyKeyReplaysOrConflicts() throws Exception {
        final UUID execution = insertFailedExecution("student-1", "COMPLETED", INFRA_ERROR);
        final UUID other = insertFailedExecution("student-2", "COMPLETED", INFRA_ERROR, "attempt-other");

        mockMvc.perform(asTeacher(regrade(execution, "same-key"))).andExpect(status().isAccepted());
        mockMvc.perform(asTeacher(regrade(execution, "same-key")))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.execution_id").value(execution.toString()))
                .andExpect(jsonPath("$.status").value("QUEUED"));
        assertThat(jobOf(execution)).containsEntry("regrade_count", 1);

        mockMvc.perform(asTeacher(regrade(other, "same-key")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE).value("SANDBOX_IDEMPOTENCY_CONFLICT"));
        assertThat(jobOf(other)).containsEntry("regrade_count", 0);

        mockMvc.perform(asTeacher(regrade(execution, "another-key")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE).value("SANDBOX_EXECUTION_NOT_REGRADABLE"));
    }

    @Test
    @DisplayName("the per-student in-flight limit does not strand the teacher")
    void studentLimitIsNotApplied() throws Exception {
        final UUID execution = insertFailedExecution("student-1", "COMPLETED", INFRA_ERROR);
        for (int i = 0; i < 3; i++) {
            insertExecutionWithJob("student-1", "RUNNING", "RUNNING", null, "attempt-busy-" + i);
        }

        mockMvc.perform(asTeacher(regrade(execution, "key-1"))).andExpect(status().isAccepted());
    }

    @Test
    @DisplayName("a full global queue answers 429 with Retry-After and leaves the execution untouched")
    void globalQueueLimitIsApplied() throws Exception {
        final UUID execution = insertFailedExecution("student-1", "COMPLETED", INFRA_ERROR);
        for (int i = 0; i < 100; i++) {
            jdbcTemplate.update("INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, "
                    + "status) VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', ?, 'course-1', ?, 'QUEUED')",
                    UUID.randomUUID(), "bulk-" + i, "bulk-key-" + i);
        }

        mockMvc.perform(asTeacher(regrade(execution, "key-1")))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath(CODE).value("SANDBOX_QUEUE_FULL"));

        assertThat(statusOf(execution)).isEqualTo("INTERNAL_ERROR");
        assertThat(jobOf(execution)).containsEntry("regrade_count", 0);
        assertThat(count("SELECT COUNT(*) FROM execution_regrade")).isZero();
    }

    @Test
    @DisplayName("the new run closes the execution with its own ExecutionCompleted; the attempt counts once")
    void theNewRunEmitsItsOwnEvent() throws Exception {
        final UUID execution = insertRunningExecution("student-1", "run-1");
        receive.receive(jobIdOf(execution), "run-1", INFRA_ERROR);
        assertThat(statusOf(execution)).isEqualTo("INTERNAL_ERROR");
        assertThat(runNumbersOfEvents(execution)).containsExactly(0);

        mockMvc.perform(asTeacher(regrade(execution, "key-1"))).andExpect(status().isAccepted());
        jdbcTemplate.update("UPDATE grading_job SET state = 'RUNNING', claimed_run_id = 'run-2', "
                + "claimed_run_attempt = 1, claimed_at = now() WHERE execution_id = ?", execution);
        receive.receive(jobIdOf(execution), "run-2", COMPLETED_RESULT);

        assertThat(statusOf(execution)).isEqualTo("COMPLETED");
        assertThat(runNumbersOfEvents(execution)).containsExactly(0, 1);
        assertThat(jdbcTemplate.queryForList("SELECT payload->'data'->>'status' FROM outbox_messages "
                + "WHERE aggregate_id = ? ORDER BY run_number", String.class, execution))
                .containsExactly("INTERNAL_ERROR", "COMPLETED");
        assertThat(count("SELECT COUNT(*) FROM grading_job WHERE attempt_id LIKE '" + ATTEMPT + "%'")).isEqualTo(1);
    }

    private static MockHttpServletRequestBuilder regrade(final UUID execution, final String key) {
        return post("/api/sandbox/admin/executions/{id}/regrade", execution).header(KEY_HEADER, key);
    }

    private static MockHttpServletRequestBuilder asTeacher(final MockHttpServletRequestBuilder builder) {
        return builder.header("X-Principal-Type", "user").header("X-User-Id", "11111111-1111-4111-8111-111111111124")
                .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString())
                .header("X-User-Roles", "PROFESSOR");
    }

    private static MockHttpServletRequestBuilder asAdmin(final MockHttpServletRequestBuilder builder) {
        return builder.header("X-Principal-Type", "user").header("X-User-Id", "11111111-1111-4111-8111-111111111125")
                .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString())
                .header("X-User-Roles", "ADMIN");
    }

    private UUID insertFailedExecution(final String student, final String jobState, final String result) {
        return insertFailedExecution(student, jobState, result, ATTEMPT);
    }

    private UUID insertFailedExecution(final String student, final String jobState, final String result,
                                       final String attempt) {
        final UUID execution = insertExecutionWithJob(student, "INTERNAL_ERROR", jobState, result, attempt);
        jdbcTemplate.update("UPDATE grading_job SET source_tarball = '\\x01', tests_tarball = '\\x02', "
                + "retention_until = now() + interval '1 day', completed_at = now(), claimed_run_id = 'run-1', "
                + "claimed_at = now(), run_budget_sec = 300, retry_count = 2, dispatch_retry_count = 1, redispatch_count = 1, "
                + "infra_retry_count = 1, workflow_run_id = 'wf-1' WHERE execution_id = ?", execution);
        return execution;
    }

    private UUID insertExecutionWithJob(final String student, final String executionStatus, final String jobState,
                                        final String result) {
        return insertExecutionWithJob(student, executionStatus, jobState, result, ATTEMPT);
    }

    private UUID insertExecutionWithJob(final String student, final String executionStatus, final String jobState,
                                        final String result, final String attempt) {
        final UUID execution = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, "
                + "status) VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', ?, 'course-1', ?, ?)",
                execution, student, "key-" + execution, executionStatus);
        jdbcTemplate.update("INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                + "tests_repo, tests_sha, tests_path, profile_id, state, result, grading_config, "
                + "pipeline_target_id) VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', 'java21-junit', ?, "
                + "CAST(? AS jsonb), CAST(? AS jsonb), 1)",
                execution, attempt + "-" + execution.toString().substring(0, 8), SHA, SHA, jobState, result, CONFIG);
        return execution;
    }

    private UUID insertRunningExecution(final String student, final String run) {
        final UUID execution = insertExecutionWithJob(student, "RUNNING", "RUNNING", null, ATTEMPT);
        jdbcTemplate.update("UPDATE grading_job SET claimed_run_id = ?, claimed_run_attempt = 1, "
                + "claimed_at = now() WHERE execution_id = ?", run, execution);
        return execution;
    }

    private Map<String, Object> jobOf(final UUID execution) {
        return jdbcTemplate.queryForMap("SELECT * FROM grading_job WHERE execution_id = ?", execution);
    }

    private long jobIdOf(final UUID execution) {
        return jdbcTemplate.queryForObject("SELECT job_id FROM grading_job WHERE execution_id = ?", Long.class,
                execution);
    }

    private String statusOf(final UUID execution) {
        return jdbcTemplate.queryForObject("SELECT status FROM executions WHERE id = ?", String.class, execution);
    }

    private List<Integer> runNumbersOfEvents(final UUID execution) {
        return jdbcTemplate.queryForList("SELECT run_number FROM outbox_messages WHERE aggregate_id = ? "
                + "AND type = 'ExecutionCompleted' ORDER BY run_number", Integer.class, execution);
    }

    private long count(final String sql) {
        return jdbcTemplate.queryForObject(sql, Long.class);
    }
}
