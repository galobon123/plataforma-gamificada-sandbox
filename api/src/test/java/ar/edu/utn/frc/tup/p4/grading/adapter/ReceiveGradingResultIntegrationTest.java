package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedEvent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * HU-2.3-T4/T5 against real PostgreSQL: a delivered result completes the job
 * with its score and emits exactly one ExecutionCompleted; repeating it
 * changes nothing.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReceiveGradingResultIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String RUN = "run-1";
    private static final String CONFIG = "{\"schemaVersion\":1,\"profile\":\"java21-junit\","
            + "\"image\":\"runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa\","
            + "\"suites\":[{\"id\":\"basicos\",\"name\":\"Basicos\",\"points\":100,"
            + "\"select\":{\"classes\":[\"ej4.BasicTest\"]},\"scoring\":\"proportional\"}]}";

    @Autowired
    private ReceiveGradingResult receive;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MeterRegistry meterRegistry;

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

    private static String result(final String status) {
        return "{\"status\":\"" + status + "\",\"compilation\":{\"status\":\"OK\"},"
                + "\"suites\":[{\"id\":\"basicos\",\"status\":\"COMPLETED\",\"discovered\":["
                + "{\"class_name\":\"ej4.BasicTest\",\"method_name\":\"a\"},"
                + "{\"class_name\":\"ej4.BasicTest\",\"method_name\":\"b\"}]}],"
                + "\"tests\":[{\"suite\":\"basicos\",\"class_name\":\"ej4.BasicTest\","
                + "\"method_name\":\"a\",\"tags\":[],\"status\":\"PASSED\"}]}";
    }

    @ParameterizedTest
    @CsvSource({"COMPLETED,COMPLETED", "TIMEOUT,TIMEOUT", "OOM,MEMORY_LIMIT"})
    void scoredResultCompletesTheJobWithOneEventCarryingTheScore(
            final String reported, final String publicStatus) throws Exception {
        final long jobId = insertRunningJob();

        receive.receive(jobId, RUN, result(reported));

        assertThat(stateOf(jobId)).isEqualTo("COMPLETED");
        assertThat(scoreOf(jobId, "score_earned")).isEqualByComparingTo("50");
        assertThat(scoreOf(jobId, "score_max")).isEqualByComparingTo("100");
        final var data = onlyEventOf(jobId);
        assertThat(data.status()).isEqualTo(publicStatus);
        assertThat(data.score().earned()).isEqualByComparingTo("50");
        assertThat(data.score().max()).isEqualByComparingTo("100");

        assertThat(meterRegistry.get("grading.jobs.queue.duration")
                .tag("status", publicStatus).timer().count()).isGreaterThanOrEqualTo(1);
        assertThat(meterRegistry.get("grading.jobs.execution.duration")
                .tag("status", publicStatus).timer().count()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void infraErrorCompletesTheJobWithoutScoreAndTheEventHasNone() throws Exception {
        final long jobId = insertRunningJob();

        receive.receive(jobId, RUN, result("INFRA_ERROR"));

        assertThat(stateOf(jobId)).isEqualTo("COMPLETED");
        assertThat(scoreOf(jobId, "score_earned")).isNull();
        assertThat(scoreOf(jobId, "score_max")).isNull();
        final var data = onlyEventOf(jobId);
        assertThat(data.status()).isEqualTo("INTERNAL_ERROR");
        assertThat(data.score()).isNull();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "not json", "{\"status\":"})
    void unreadableResultIsRejectedAndTheJobStaysRunning(final String unreadable) {
        final long jobId = insertRunningJob();

        assertThatThrownBy(() -> receive.receive(jobId, RUN, unreadable))
                .isInstanceOf(ar.edu.utn.frc.tup.p4.grading.domain.InvalidAgentResultException.class);

        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT result IS NULL FROM grading_job WHERE job_id = ?", Boolean.class, jobId)).isTrue();
        assertThat(eventCount(jobId)).isZero();
    }

    @Test
    void repeatedDeliveryIsANoOpWithASingleEvent() throws Exception {
        final long jobId = insertRunningJob();
        receive.receive(jobId, RUN, result("COMPLETED"));
        final String storedResult = jdbcTemplate.queryForObject(
                "SELECT result::text FROM grading_job WHERE job_id = ?", String.class, jobId);

        final long countBefore = meterRegistry.get("grading.jobs.queue.duration")
                .tag("status", "COMPLETED").timer().count();

        receive.receive(jobId, RUN, result("COMPLETED"));
        receive.receive(jobId, RUN, result("TIMEOUT"));

        assertThat(meterRegistry.get("grading.jobs.queue.duration")
                .tag("status", "COMPLETED").timer().count()).isEqualTo(countBefore);
        assertThat(stateOf(jobId)).isEqualTo("COMPLETED");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT result::text FROM grading_job WHERE job_id = ?", String.class, jobId))
                .isEqualTo(storedResult);
        assertThat(onlyEventOf(jobId).status()).isEqualTo("COMPLETED");
    }

    @Test
    void deliveryFromAnotherRunIsRejectedBeforeAndAfterCompletion() {
        final long jobId = insertRunningJob();

        assertThatThrownBy(() -> receive.receive(jobId, "run-2", result("COMPLETED")))
                .isInstanceOf(ar.edu.utn.frc.tup.p4.grading.domain.StaleClaimException.class);
        assertThat(stateOf(jobId)).isEqualTo("RUNNING");

        receive.receive(jobId, RUN, result("COMPLETED"));
        assertThatThrownBy(() -> receive.receive(jobId, "run-2", result("COMPLETED")))
                .isInstanceOf(ar.edu.utn.frc.tup.p4.grading.domain.StaleClaimException.class);
        assertThat(eventCount(jobId)).isEqualTo(1);
    }

    // HU-5.6-T8: the original run never claimed, or lost the job to the switch; its result must not count.
    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "DISPATCHED"})
    void aLateResultOfTheOriginalRunIsRejectedWhileTheJobIsBackBeforeRunning(final String state) {
        final long jobId = insertRunningJob();
        jdbcTemplate.update("UPDATE grading_job SET state = ?, claimed_run_id = NULL, claimed_at = NULL "
                + "WHERE job_id = ?", state, jobId);

        assertThatThrownBy(() -> receive.receive(jobId, RUN, result("COMPLETED")))
                .isInstanceOf(ar.edu.utn.frc.tup.p4.grading.domain.StaleClaimException.class);

        assertThat(stateOf(jobId)).isEqualTo(state);
        assertThat(eventCount(jobId)).isZero();
    }

    private static String infraError(final String code) {
        return "{\"status\":\"INFRA_ERROR\",\"cause\":{\"code\":\"" + code + "\",\"detail\":\"x\"}}";
    }

    // Issue #555: the first retryable INFRA_ERROR requeues the job; the execution stays open and silent.
    @Test
    void aRetryableInfraErrorRequeuesTheJobWithoutClosingTheExecution() {
        final long jobId = insertRunningJob();

        receive.receive(jobId, RUN, infraError("runner_unavailable"));

        assertThat(jdbcTemplate.queryForMap("SELECT state, infra_retry_count, claimed_run_id, claimed_at, "
                + "workflow_run_id, dispatched_at, completed_at, retry_count, dispatch_retry_count "
                + "FROM grading_job WHERE job_id = ?", jobId))
                .containsEntry("state", "PENDING")
                .containsEntry("infra_retry_count", 1)
                .containsEntry("claimed_run_id", null)
                .containsEntry("claimed_at", null)
                .containsEntry("workflow_run_id", null)
                .containsEntry("dispatched_at", null)
                .containsEntry("completed_at", null)
                .containsEntry("retry_count", 0)
                .containsEntry("dispatch_retry_count", 0);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM executions WHERE id = ?", String.class,
                executionIdOf(jobId))).isEqualTo("QUEUED");
        assertThat(eventCount(jobId)).isZero();
    }

    @Test
    void theSecondInfraErrorIsFinalWithASingleEvent() throws Exception {
        final long jobId = insertRunningJob();
        receive.receive(jobId, RUN, infraError("download_failed"));
        jdbcTemplate.update("UPDATE grading_job SET state = 'RUNNING', claimed_run_id = 'run-2', "
                + "claimed_run_attempt = 1, claimed_at = now() WHERE job_id = ?", jobId);

        receive.receive(jobId, "run-2", infraError("download_failed"));

        assertThat(stateOf(jobId)).isEqualTo("COMPLETED");
        assertThat(jdbcTemplate.queryForObject("SELECT infra_retry_count FROM grading_job WHERE job_id = ?",
                Integer.class, jobId)).isEqualTo(1);
        assertThat(onlyEventOf(jobId).status()).isEqualTo("INTERNAL_ERROR");
    }

    @Test
    void aNonRetryableCauseIsFinalFromTheFirstInfraError() throws Exception {
        final long jobId = insertRunningJob();

        receive.receive(jobId, RUN, infraError("manifest_rejected"));

        assertThat(stateOf(jobId)).isEqualTo("COMPLETED");
        assertThat(onlyEventOf(jobId).status()).isEqualTo("INTERNAL_ERROR");
    }

    @Test
    void aRepeatOfTheRetriedRunIsRejectedAsStale() {
        final long jobId = insertRunningJob();
        receive.receive(jobId, RUN, infraError("result_not_delivered"));

        assertThatThrownBy(() -> receive.receive(jobId, RUN, infraError("result_not_delivered")))
                .isInstanceOf(ar.edu.utn.frc.tup.p4.grading.domain.StaleClaimException.class);

        assertThat(stateOf(jobId)).isEqualTo("PENDING");
        assertThat(jdbcTemplate.queryForObject("SELECT infra_retry_count FROM grading_job WHERE job_id = ?",
                Integer.class, jobId)).isEqualTo(1);
    }

    private ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedData onlyEventOf(final long jobId)
            throws Exception {
        final UUID executionId = executionIdOf(jobId);
        assertThat(eventCount(jobId)).isEqualTo(1);
        final String payload = jdbcTemplate.queryForObject(
                "SELECT payload::text FROM outbox_messages WHERE aggregate_id = ?", String.class, executionId);
        return mapper.readValue(payload, ExecutionCompletedEvent.class).data();
    }

    private int eventCount(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_messages WHERE aggregate_id = ? AND type = 'ExecutionCompleted'",
                Integer.class, executionIdOf(jobId));
    }

    private UUID executionIdOf(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT execution_id FROM grading_job WHERE job_id = ?", UUID.class, jobId);
    }

    private String stateOf(final long jobId) {
        return jdbcTemplate.queryForObject("SELECT state FROM grading_job WHERE job_id = ?", String.class, jobId);
    }

    private BigDecimal scoreOf(final long jobId, final String column) {
        return jdbcTemplate.queryForObject(
                "SELECT " + column + " FROM grading_job WHERE job_id = ?", BigDecimal.class, jobId);
    }

    private long insertRunningJob() {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, status) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', 'student-1', 'course-1', ?, 'QUEUED')",
                executionId, "key-" + executionId);
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, claimed_run_id, "
                        + "claimed_run_attempt, claimed_at, grading_config, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'attempt-1', 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', 'RUNNING', ?, 1, now(), ?::jsonb, 1)",
                executionId, SHA, SHA, RUN, CONFIG);
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?", Long.class, executionId);
    }
}
