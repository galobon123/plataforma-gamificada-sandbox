package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.adapter.GradingJobService;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Closing a dry-run job, by any of the four paths, leaves no row in executions or outbox_messages.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DryRunCloseWithoutOutboxIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";
    private static final String RESULT_JSON = "{\"status\":\"COMPLETED\"}";

    @Autowired
    private GradingJobWriter writer;

    @Autowired
    private GradingJobService service;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void datasourceProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.defer-datasource-initialization", () -> "false");
    }

    @BeforeEach
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM outbox_messages");
        jdbcTemplate.update("DELETE FROM grading_job");
        jdbcTemplate.update("DELETE FROM executions");
    }

    @Test
    void acceptResultOnADryRunWritesNoOutboxRow() {
        final long jobId = insertDryRunJob(UUID.randomUUID(), "RUNNING");

        service.acceptResult(jobId, "run-1", RESULT_JSON, new BigDecimal("87.50"), new BigDecimal("100"));

        final Map<String, Object> job = jobOf(jobId);
        assertThat(job.get("state")).isEqualTo("COMPLETED");
        assertThat(job.get("result")).isNotNull();
        assertThat((BigDecimal) job.get("score_earned")).isEqualByComparingTo("87.50");
        assertThat((BigDecimal) job.get("score_max")).isEqualByComparingTo("100");
        assertNothingWasEmittedOrClosed();
    }

    @Test
    void markInfraFailedOnADryRunWritesNoOutboxRow() {
        final UUID executionId = UUID.randomUUID();
        final long jobId = insertDryRunJob(executionId, "PENDING");
        final GradingJob job = GradingJob.pending(jobId, executionId);
        job.markInfraFailed(Instant.now());

        assertThat(writer.markInfraFailed(job)).isTrue();

        assertThat(jobOf(jobId).get("state")).isEqualTo("INFRA_FAILED");
        assertNothingWasEmittedOrClosed();
    }

    @Test
    void markInfraFailedFromDispatchedOnADryRunWritesNoOutboxRow() {
        final UUID executionId = UUID.randomUUID();
        final long jobId = insertDryRunJob(executionId, "DISPATCHED");
        final GradingJob job = GradingJob.dispatched(jobId, executionId);
        job.markInfraFailed(Instant.now());

        assertThat(writer.markInfraFailedFromDispatched(job)).isTrue();

        assertThat(jobOf(jobId).get("state")).isEqualTo("INFRA_FAILED");
        assertNothingWasEmittedOrClosed();
    }

    @Test
    void markTimedOutFromRunningOnADryRunWritesNoOutboxRow() {
        final UUID executionId = UUID.randomUUID();
        final long jobId = insertDryRunJob(executionId, "RUNNING");
        final GradingJob job = GradingJob.running(jobId, executionId);
        job.markTimedOut(Instant.now());

        assertThat(writer.markTimedOutFromRunning(job)).isTrue();

        assertThat(jobOf(jobId).get("state")).isEqualTo("TIMED_OUT");
        assertNothingWasEmittedOrClosed();
    }

    @Test
    void aDryRunWithAnExecutionRowStillWritesNoOutboxRow() {
        final UUID executionId = UUID.randomUUID();
        insertQueuedExecution(executionId);
        final long jobId = insertDryRunJob(executionId, "RUNNING");

        service.acceptResult(jobId, "run-1", RESULT_JSON, new BigDecimal("87.50"), new BigDecimal("100"));

        assertThat(jobOf(jobId).get("state")).isEqualTo("COMPLETED");
        assertThat(count("outbox_messages")).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM executions WHERE id = ?", String.class, executionId)).isEqualTo("QUEUED");
    }

    @Test
    void markInfraFailedOnADryRunWithAnExecutionRowWritesNoOutboxRow() {
        final UUID executionId = UUID.randomUUID();
        insertQueuedExecution(executionId);
        final long jobId = insertDryRunJob(executionId, "PENDING");
        final GradingJob job = GradingJob.pending(jobId, executionId);
        job.markInfraFailed(Instant.now());

        assertThat(writer.markInfraFailed(job)).isTrue();

        assertClosedWithoutTouchingTheExecution(jobId, executionId, "INFRA_FAILED");
    }

    @Test
    void markInfraFailedFromDispatchedOnADryRunWithAnExecutionRowWritesNoOutboxRow() {
        final UUID executionId = UUID.randomUUID();
        insertQueuedExecution(executionId);
        final long jobId = insertDryRunJob(executionId, "DISPATCHED");
        final GradingJob job = GradingJob.dispatched(jobId, executionId);
        job.markInfraFailed(Instant.now());

        assertThat(writer.markInfraFailedFromDispatched(job)).isTrue();

        assertClosedWithoutTouchingTheExecution(jobId, executionId, "INFRA_FAILED");
    }

    @Test
    void markTimedOutFromRunningOnADryRunWithAnExecutionRowWritesNoOutboxRow() {
        final UUID executionId = UUID.randomUUID();
        insertQueuedExecution(executionId);
        final long jobId = insertDryRunJob(executionId, "RUNNING");
        final GradingJob job = GradingJob.running(jobId, executionId);
        job.markTimedOut(Instant.now());

        assertThat(writer.markTimedOutFromRunning(job)).isTrue();

        assertClosedWithoutTouchingTheExecution(jobId, executionId, "TIMED_OUT");
    }

    @Test
    void aRealJobStillWritesItsOutboxRow() {
        final UUID executionId = UUID.randomUUID();
        insertQueuedExecution(executionId);
        final long jobId = insertRealJob(executionId);

        service.acceptResult(jobId, "run-1", RESULT_JSON, new BigDecimal("87.50"), new BigDecimal("100"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_messages WHERE aggregate_id = ?", Integer.class, executionId))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM executions WHERE id = ?", String.class, executionId)).isEqualTo("COMPLETED");
    }

    private void assertClosedWithoutTouchingTheExecution(final long jobId, final UUID executionId,
                                                         final String jobState) {
        assertThat(jobOf(jobId).get("state")).isEqualTo(jobState);
        assertThat(count("outbox_messages")).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM executions WHERE id = ?", String.class, executionId)).isEqualTo("QUEUED");
    }

    private void assertNothingWasEmittedOrClosed() {
        assertThat(count("outbox_messages")).isZero();
        assertThat(count("executions")).isZero();
    }

    private Integer count(final String table) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private Map<String, Object> jobOf(final long jobId) {
        return jdbcTemplate.queryForMap("SELECT * FROM grading_job WHERE job_id = ?", jobId);
    }

    private void insertQueuedExecution(final UUID executionId) {
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, status) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', 'student-1', 'course-1', ?, 'QUEUED')",
                executionId, "key-" + executionId);
    }

    private long insertDryRunJob(final UUID executionId, final String jobState) {
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, claimed_run_id, "
                        + "claimed_run_attempt, claimed_at, is_dry_run, draft_config, config_sha256, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'attempt-1', 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', ?, 'run-1', 1, now(), true, '{}', ?, 1)",
                executionId, SHA, SHA, jobState, "a".repeat(64));
        return jobIdOf(executionId);
    }

    private long insertRealJob(final UUID executionId) {
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, claimed_run_id, "
                        + "claimed_run_attempt, claimed_at, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'attempt-1', 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', 'RUNNING', 'run-1', 1, now(), 1)",
                executionId, SHA, SHA);
        return jobIdOf(executionId);
    }

    private long jobIdOf(final UUID executionId) {
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?", Long.class, executionId);
    }
}
