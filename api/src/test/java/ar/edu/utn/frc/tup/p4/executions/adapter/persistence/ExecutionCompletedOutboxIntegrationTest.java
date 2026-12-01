package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.grading.adapter.GradingJobService;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedData;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration test for ExecutionCompleted outbox event emission on terminal grading job writes.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ExecutionCompletedOutboxIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String STUDENT = "student-phase1";
    private static final String SHA = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    @Autowired
    private GradingJobWriter writer;

    @Autowired
    private GradingJobService service;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ExecutionCompletedOutboxPublisher outboxPublisher;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final ObjectMapper mapper = new ObjectMapper();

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
    void acceptResultWritesExecutionCompletedOutboxRowWithScore() throws Exception {
        final long jobId = insertQueuedExecutionWithJob(STUDENT, "RUNNING");
        final UUID executionId = executionIdOf(jobId);

        service.acceptResult(jobId, "run-1", "{\"status\":\"COMPLETED\"}",
                new BigDecimal("87.50"), new BigDecimal("100"));

        final List<Map<String, Object>> outboxRows = jdbcTemplate.queryForList(
                "SELECT * FROM outbox_messages WHERE aggregate_id = ?", executionId);
        assertThat(outboxRows).hasSize(1);

        final Map<String, Object> row = outboxRows.get(0);
        assertThat(row.get("aggregate_type")).isEqualTo("Execution");
        assertThat(row.get("type")).isEqualTo("ExecutionCompleted");
        assertThat(row.get("status")).isEqualTo("PENDING");

        final String payloadJson = row.get("payload").toString();
        final ExecutionCompletedEvent event = mapper.readValue(payloadJson, ExecutionCompletedEvent.class);
        final ExecutionCompletedData data = event.data();

        assertThat(data.executionId()).isEqualTo(executionId.toString());
        assertThat(data.idempotencyKey()).isEqualTo("key-" + executionId);
        assertThat(data.studentId()).isEqualTo(STUDENT);
        assertThat(data.courseId()).isEqualTo("course-1");
        assertThat(data.profileId()).isEqualTo("java21-junit");
        assertThat(data.status()).isEqualTo("COMPLETED");
        assertThat(data.attemptId()).isEqualTo("attempt-1");
        assertThat(data.sha()).isEqualTo(SHA);
        assertThat(data.finishedAt()).isNotNull().endsWith("Z");
        assertThat(data.score()).isNotNull();
        assertThat(data.score().earned()).isEqualByComparingTo(new BigDecimal("87.50"));
        assertThat(data.score().max()).isEqualByComparingTo(new BigDecimal("100"));
        assertThat(data.runnerImageDigest()).isNull();
        assertThat(data.executorKind()).isNull();
        assertThat(payloadJson).doesNotContain("runnerImageDigest");
        assertThat(payloadJson).doesNotContain("executorKind");
    }

    @Test
    void acceptResultWritesExecutionCompletedOutboxRowWithRunnerImageAndExecutorKind() throws Exception {
        final long jobId = insertQueuedExecutionWithJob(STUDENT, "RUNNING");
        final UUID executionId = executionIdOf(jobId);
        final String digest = "ghcr.io/test/runner@sha256:" + "a".repeat(64);

        jdbcTemplate.update("UPDATE grading_job SET runner_image = ?, executor_kind = 'GITHUB_ACTIONS' WHERE job_id = ?",
                digest, jobId);

        service.acceptResult(jobId, "run-1", "{\"status\":\"COMPLETED\"}",
                new BigDecimal("87.50"), new BigDecimal("100"));

        final List<Map<String, Object>> outboxRows = jdbcTemplate.queryForList(
                "SELECT * FROM outbox_messages WHERE aggregate_id = ?", executionId);
        assertThat(outboxRows).hasSize(1);

        final String payloadJson = outboxRows.get(0).get("payload").toString();
        final ExecutionCompletedEvent event = mapper.readValue(payloadJson, ExecutionCompletedEvent.class);
        final ExecutionCompletedData data = event.data();

        assertThat(data.runnerImageDigest()).isEqualTo(digest);
        assertThat(data.executorKind()).isEqualTo("GITHUB_ACTIONS");
        assertThat(payloadJson).contains("runnerImageDigest");
        assertThat(payloadJson).contains("executorKind");
    }

    @Test
    void eventCarriesTheToolVersionFrozenAtAcceptNextToTheDigest() throws Exception {
        final long jobId = insertQueuedExecutionWithJob(STUDENT, "RUNNING");
        final String digest = "ghcr.io/test/runner@sha256:" + "a".repeat(64);
        jdbcTemplate.update("UPDATE grading_job SET runner_image = ?, tool_snapshot = ?::jsonb WHERE job_id = ?",
                digest, "{\"image\":\"" + digest + "\",\"tool_version\":\"1.2.2\",\"cpus\":1.50,\"pids\":128,"
                        + "\"timeout_sec\":60,\"memory_mb\":512,\"max_timeout_sec\":300,\"max_memory_mb\":1024}",
                jobId);

        service.acceptResult(jobId, "run-1", "{\"status\":\"COMPLETED\"}",
                new BigDecimal("87.50"), new BigDecimal("100"));

        final JsonNode data = outboxPayloadOf(jobId).path("data");
        assertThat(data.path("toolVersion").asText()).isEqualTo("1.2.2");
        assertThat(data.path("runnerImageDigest").asText()).isEqualTo(digest);
        assertThat(data.has("cpus")).isFalse();
        assertThat(data.has("toolSnapshot")).isFalse();
    }

    @Test
    void eventOfALegacyJobKeepsTheDigestAndOmitsTheToolVersion() throws Exception {
        final long jobId = insertQueuedExecutionWithJob(STUDENT, "RUNNING");
        final String digest = "ghcr.io/test/runner@sha256:" + "a".repeat(64);
        jdbcTemplate.update("UPDATE grading_job SET runner_image = ? WHERE job_id = ?", digest, jobId);

        service.acceptResult(jobId, "run-1", "{\"status\":\"COMPLETED\"}",
                new BigDecimal("87.50"), new BigDecimal("100"));

        final JsonNode data = outboxPayloadOf(jobId).path("data");
        assertThat(data.path("runnerImageDigest").asText()).isEqualTo(digest);
        assertThat(data.has("toolVersion")).isFalse();
    }

    @Test
    void aBlankToolVersionNeverStopsTheExecutionFromClosing() throws Exception {
        assertClosesWithoutToolVersion("\"  \"");
    }

    @Test
    void aNonStringToolVersionNeverStopsTheExecutionFromClosing() throws Exception {
        assertClosesWithoutToolVersion("5");
    }

    private void assertClosesWithoutToolVersion(final String snapshotVersion) throws Exception {
        final long jobId = insertQueuedExecutionWithJob(STUDENT, "RUNNING");
        final String digest = "ghcr.io/test/runner@sha256:" + "a".repeat(64);
        jdbcTemplate.update("UPDATE grading_job SET runner_image = ?, tool_snapshot = ?::jsonb WHERE job_id = ?",
                digest, "{\"image\":\"" + digest + "\",\"tool_version\":" + snapshotVersion
                        + ",\"cpus\":1.50,\"pids\":128,\"timeout_sec\":60,\"memory_mb\":512,"
                        + "\"max_timeout_sec\":300,\"max_memory_mb\":1024}",
                jobId);

        service.acceptResult(jobId, "run-1", "{\"status\":\"COMPLETED\"}",
                new BigDecimal("87.50"), new BigDecimal("100"));

        final JsonNode data = outboxPayloadOf(jobId).path("data");
        assertThat(data.path("runnerImageDigest").asText()).isEqualTo(digest);
        assertThat(data.has("toolVersion")).isFalse();
    }

    private JsonNode outboxPayloadOf(final long jobId) throws Exception {
        final String payload = jdbcTemplate.queryForObject(
                "SELECT CAST(payload AS text) FROM outbox_messages WHERE aggregate_id = ?", String.class,
                executionIdOf(jobId));
        return mapper.readTree(payload);
    }

    @Test
    void markInfraFailedWritesExecutionCompletedOutboxRowWithInternalErrorAndNoScore() throws Exception {
        final long jobId = insertQueuedExecutionWithJob(STUDENT, "PENDING");
        final UUID executionId = executionIdOf(jobId);

        final GradingJob job = GradingJob.pending(jobId, executionId);
        job.markInfraFailed(Instant.now());
        writer.markInfraFailed(job);

        final List<Map<String, Object>> outboxRows = jdbcTemplate.queryForList(
                "SELECT * FROM outbox_messages WHERE aggregate_id = ?", executionId);
        assertThat(outboxRows).hasSize(1);

        final Map<String, Object> row = outboxRows.get(0);
        assertThat(row.get("type")).isEqualTo("ExecutionCompleted");

        final String payloadJson = row.get("payload").toString();
        final ExecutionCompletedEvent event = mapper.readValue(payloadJson, ExecutionCompletedEvent.class);
        final ExecutionCompletedData data = event.data();

        assertThat(data.executionId()).isEqualTo(executionId.toString());
        assertThat(data.status()).isEqualTo("INTERNAL_ERROR");
        assertThat(data.attemptId()).isEqualTo("attempt-1");
        assertThat(data.sha()).isEqualTo(SHA);
        assertThat(data.score()).isNull();
    }

    @Test
    void callingAcceptResultTwiceDoesNotDuplicateOutboxRow() {
        final long jobId = insertQueuedExecutionWithJob(STUDENT, "RUNNING");
        final UUID executionId = executionIdOf(jobId);

        service.acceptResult(jobId, "run-1", "{\"status\":\"COMPLETED\"}",
                new BigDecimal("87.50"), new BigDecimal("100"));

        assertThatThrownBy(() -> service.acceptResult(jobId, "run-1", "{\"status\":\"COMPLETED\"}",
                new BigDecimal("87.50"), new BigDecimal("100"))).isInstanceOf(RuntimeException.class);

        final Integer outboxCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_messages WHERE aggregate_id = ?", Integer.class, executionId);
        assertThat(outboxCount).isEqualTo(1);
    }

    @Test
    void duplicateOutboxInsertAfterPublicationIsIgnoredAndEmitsNoDuplicateRow() throws Exception {
        final long jobId = insertQueuedExecutionWithJob(STUDENT, "RUNNING");
        final UUID executionId = executionIdOf(jobId);

        service.acceptResult(jobId, "run-1", "{\"status\":\"COMPLETED\"}",
                new BigDecimal("90.00"), new BigDecimal("100"));

        final List<Map<String, Object>> outboxRowsBefore = jdbcTemplate.queryForList(
                "SELECT * FROM outbox_messages WHERE aggregate_id = ?", executionId);
        assertThat(outboxRowsBefore).hasSize(1);
        final UUID originalOutboxId = (UUID) outboxRowsBefore.get(0).get("id");

        // Simular que el relay proceso y publico el mensaje en Kafka
        // (transicion a status = 'PUBLISHED').
        jdbcTemplate.update("UPDATE outbox_messages SET status = 'PUBLISHED', published_at = now() WHERE id = ?",
                originalOutboxId);

        // Intento de reinsercion posterior a la publicacion
        // (por reentrega o duplicado de cierre).
        outboxPublisher.publishIfClosed(jobId, "COMPLETED", 1);

        final List<Map<String, Object>> outboxRowsAfter = jdbcTemplate.queryForList(
                "SELECT * FROM outbox_messages WHERE aggregate_id = ?", executionId);
        assertThat(outboxRowsAfter).hasSize(1);
        assertThat(outboxRowsAfter.get(0).get("id")).isEqualTo(originalOutboxId);
        assertThat(outboxRowsAfter.get(0).get("status")).isEqualTo("PUBLISHED");
    }

    @Test
    void staleWriteEmitsNoOutboxRowWhenExecutionIsAlreadyTerminal() {
        final long jobId = insertQueuedExecutionWithJob(STUDENT, "PENDING");
        final UUID executionId = executionIdOf(jobId);

        jdbcTemplate.update("UPDATE executions SET status = 'COMPLETED' WHERE id = ?", executionId);

        final GradingJob job = GradingJob.pending(jobId, executionId);
        job.markInfraFailed(Instant.now());
        writer.markInfraFailed(job);

        final Integer outboxCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_messages WHERE aggregate_id = ?", Integer.class, executionId);
        assertThat(outboxCount).isEqualTo(0);
    }

    @Test
    void failingTransactionRollsBackJobExecutionAndOutboxUpdate() {
        final long jobId = insertQueuedExecutionWithJob(STUDENT, "RUNNING");
        final UUID executionId = executionIdOf(jobId);

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            service.acceptResult(jobId, "run-1", "{\"status\":\"COMPLETED\"}",
                    new BigDecimal("50"), new BigDecimal("100"));
            throw new IllegalStateException("Simulated transaction failure");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT state FROM grading_job WHERE job_id = ?", String.class, jobId)).isEqualTo("RUNNING");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM executions WHERE id = ?", String.class, executionId)).isEqualTo("QUEUED");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_messages WHERE aggregate_id = ?", Integer.class, executionId)).isEqualTo(0);
    }

    private UUID executionIdOf(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT execution_id FROM grading_job WHERE job_id = ?", UUID.class, jobId);
    }

    private long insertQueuedExecutionWithJob(final String studentId, final String jobState) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, status) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', ?, 'course-1', ?, 'QUEUED')",
                executionId, studentId, "key-" + executionId);
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, claimed_run_id, "
                        + "claimed_run_attempt, claimed_at, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'attempt-1', 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', ?, 'run-1', 1, now(), 1)",
                executionId, SHA, SHA, jobState);
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?", Long.class, executionId);
    }
}
