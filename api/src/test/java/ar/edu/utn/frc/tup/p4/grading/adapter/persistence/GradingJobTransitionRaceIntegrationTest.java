package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.adapter.GradingJobService;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.StaleClaimException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Invariants of the guarded {@code grading_job} transitions under real PostgreSQL with several
 * threads on the same row: one winner per transition, one {@code ExecutionCompleted} event per
 * close, no state change once the job is terminal, and no half-closed job when the outbox write
 * of the same transaction fails.
 *
 * <p>Every race starts all threads on a {@link CyclicBarrier}; the assertions hold for any
 * interleaving, so no test depends on timing.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GradingJobTransitionRaceIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String RUN = "run-1";
    private static final String COMPLETED_RESULT = "{\"status\":\"COMPLETED\"}";
    private static final Instant WHEN = Instant.parse("2026-10-24T12:00:00Z");
    private static final int THREADS = 8;
    private static final int ROUNDS = 10;

    @Autowired
    private GradingJobService service;

    @Autowired
    private GradingJobWriter writer;

    @Autowired
    private GradingJobRepository repository;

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
    @AfterEach
    void cleanTables() {
        jdbcTemplate.execute("DROP TRIGGER IF EXISTS reject_outbox ON outbox_messages");
        jdbcTemplate.update("DELETE FROM outbox_messages");
        jdbcTemplate.update("DELETE FROM grading_job");
        jdbcTemplate.update("DELETE FROM executions");
    }

    @Test
    void ofManySimultaneousDeliveriesOfOneResultExactlyOneClosesTheJob() throws Exception {
        final long jobId = insertJob("RUNNING", "QUEUED");

        final List<Boolean> outcomes = race(copies(THREADS, () -> accept(jobId, RUN)));

        assertThat(outcomes).containsOnlyOnce(true);
        assertThat(row(jobId)).containsEntry("state", "COMPLETED");
        assertThat(executionStatus(jobId)).isEqualTo("COMPLETED");
        assertThat(outboxStatuses(jobId)).containsExactly("COMPLETED");
    }

    @Test
    void aResultAndTheTimeoutSweepNeverBothCloseTheSameRunningJob() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            final long jobId = insertJob("RUNNING", "RUNNING");

            final List<Boolean> outcomes = race(List.of(
                    () -> accept(jobId, RUN),
                    () -> writer.markTimedOutFromRunning(timedOutFromRunning(jobId))));

            assertThat(outcomes).as("round %d", round).containsOnlyOnce(true);
            final Map<String, Object> job = row(jobId);
            if ("COMPLETED".equals(job.get("state"))) {
                assertThat(job.get("result")).isNotNull();
                assertThat(executionStatus(jobId)).isEqualTo("COMPLETED");
                assertThat(outboxStatuses(jobId)).containsExactly("COMPLETED");
            } else {
                assertThat(job).containsEntry("state", "TIMED_OUT").containsEntry("result", null);
                assertThat(executionStatus(jobId)).isEqualTo("INTERNAL_ERROR");
                assertThat(outboxStatuses(jobId)).containsExactly("INTERNAL_ERROR");
            }
        }
    }

    @Test
    void ofManySimultaneousWatchdogsOnlyOneGivesUpADispatchedJobAndItEmitsOneEvent() throws Exception {
        final long jobId = insertJob("DISPATCHED", "QUEUED");

        final List<Boolean> outcomes = race(copies(THREADS,
                () -> writer.markInfraFailedFromDispatched(infraFailedFromDispatched(jobId))));

        assertThat(outcomes).containsOnlyOnce(true);
        assertThat(row(jobId)).containsEntry("state", "INFRA_FAILED");
        assertThat(outboxStatuses(jobId)).containsExactly("INTERNAL_ERROR");
    }

    @Test
    void ofManySimultaneousWatchdogsOnlyOneRedispatchesAJobAndItCountsOnce() throws Exception {
        final long jobId = insertJob("DISPATCHED", "QUEUED");

        final List<Boolean> outcomes = race(copies(THREADS,
                () -> writer.markRedispatchedFromDispatched(redispatched(jobId))));

        assertThat(outcomes).containsOnlyOnce(true);
        assertThat(row(jobId)).containsEntry("state", "PENDING").containsEntry("redispatch_count", 1);
    }

    @Test
    void aJobIsNeverBothGivenUpAndRedispatchedByTwoWatchdogs() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            final long jobId = insertJob("DISPATCHED", "QUEUED");

            final List<Boolean> outcomes = race(List.of(
                    () -> writer.markInfraFailedFromDispatched(infraFailedFromDispatched(jobId)),
                    () -> writer.markRedispatchedFromDispatched(redispatched(jobId))));

            assertThat(outcomes).as("round %d", round).containsOnlyOnce(true);
            final Map<String, Object> job = row(jobId);
            if ("INFRA_FAILED".equals(job.get("state"))) {
                assertThat(job).containsEntry("redispatch_count", 0);
                assertThat(outboxStatuses(jobId)).containsExactly("INTERNAL_ERROR");
            } else {
                assertThat(job).containsEntry("state", "PENDING").containsEntry("redispatch_count", 1);
                assertThat(outboxStatuses(jobId)).isEmpty();
            }
        }
    }

    @Test
    void ofManySimultaneousInfraErrorDeliveriesTheJobIsRequeuedOnceAndTheOldRunIsLockedOut() throws Exception {
        final long jobId = insertJob("RUNNING", "RUNNING");

        final List<Boolean> outcomes = race(copies(THREADS, () -> service.retryInfraError(jobId, RUN)));

        assertThat(outcomes).containsOnlyOnce(true);
        assertThat(row(jobId)).containsEntry("state", "PENDING")
                .containsEntry("infra_retry_count", 1)
                .containsEntry("claimed_run_id", null);
        assertThatThrownBy(() -> service.acceptResult(jobId, RUN, COMPLETED_RESULT,
                new BigDecimal("8"), new BigDecimal("10"))).isInstanceOf(StaleClaimException.class);
        assertThat(row(jobId)).containsEntry("state", "PENDING");
        assertThat(outboxStatuses(jobId)).isEmpty();
    }

    @Test
    void aResultFromARunThatDidNotClaimTheJobIsRejectedAndChangesNothing() {
        final long jobId = insertJob("RUNNING", "RUNNING");
        final String beforeTheStaleResult = snapshot(jobId);

        assertThat(accept(jobId, "run-that-never-claimed-it")).isFalse();

        assertThat(snapshot(jobId)).isEqualTo(beforeTheStaleResult);
        assertThat(outboxStatuses(jobId)).isEmpty();
        assertThat(accept(jobId, RUN)).isTrue();
        assertThat(row(jobId)).containsEntry("state", "COMPLETED");
    }

    @Test
    void aJobIsRequeuedForAnInfraErrorOnlyOnceNoMatterHowManyRunsFailIt() {
        final long jobId = insertJob("RUNNING", "RUNNING");
        assertThat(service.retryInfraError(jobId, RUN)).isTrue();
        // The coordinator dispatched it again and a second run claimed it.
        jdbcTemplate.update("UPDATE grading_job SET state = 'RUNNING', claimed_run_id = 'run-2', "
                + "claimed_run_attempt = 1, claimed_at = now() WHERE job_id = ?", jobId);
        final String beforeTheSecondFailure = snapshot(jobId);

        assertThat(service.retryInfraError(jobId, "run-2")).isFalse();

        assertThat(snapshot(jobId)).isEqualTo(beforeTheSecondFailure);
        assertThat(accept(jobId, "run-2")).isTrue();
        assertThat(row(jobId)).containsEntry("state", "COMPLETED").containsEntry("infra_retry_count", 1);
    }

    @Test
    void aRequeueAndTheAcceptanceOfTheSameRunNeverBothWin() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            final long jobId = insertJob("RUNNING", "RUNNING");

            final List<Boolean> outcomes = race(List.of(
                    () -> service.retryInfraError(jobId, RUN),
                    () -> accept(jobId, RUN)));

            assertThat(outcomes).as("round %d", round).containsOnlyOnce(true);
            final Map<String, Object> job = row(jobId);
            if ("PENDING".equals(job.get("state"))) {
                assertThat(job).containsEntry("infra_retry_count", 1).containsEntry("result", null);
                assertThat(outboxStatuses(jobId)).isEmpty();
            } else {
                assertThat(job).containsEntry("state", "COMPLETED").containsEntry("infra_retry_count", 0);
                assertThat(outboxStatuses(jobId)).containsExactly("COMPLETED");
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPLETED", "INFRA_FAILED", "TIMED_OUT"})
    void aTerminalJobIsLeftUntouchedByEveryGuardedTransition(final String terminalState) {
        final long jobId = insertJob(terminalState, "RUNNING");
        final String before = snapshot(jobId);

        final List<String> changedBy = new ArrayList<>();
        for (Map.Entry<String, IntSupplier> transition : guardedTransitions(jobId).entrySet()) {
            final int matched = transition.getValue().getAsInt();
            if (matched != 0 || !before.equals(snapshot(jobId))) {
                changedBy.add(transition.getKey());
            }
        }

        assertThat(changedBy).isEmpty();
        assertThat(snapshot(jobId)).isEqualTo(before);
    }

    @Test
    void aFailingOutboxWriteLeavesTheAcceptedResultTheJobAndTheExecutionUntouched() {
        final long jobId = insertJob("RUNNING", "RUNNING");
        final String before = snapshot(jobId);
        failOutboxInserts();

        assertThatThrownBy(() -> accept(jobId, RUN)).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("outbox unavailable");

        assertThat(snapshot(jobId)).isEqualTo(before);
        assertThat(executionStatus(jobId)).isEqualTo("RUNNING");
        assertThat(outboxStatuses(jobId)).isEmpty();
    }

    @Test
    void aFailingOutboxWriteLeavesTheTimedOutJobAndTheExecutionUntouched() {
        final long jobId = insertJob("RUNNING", "RUNNING");
        final String before = snapshot(jobId);
        failOutboxInserts();

        assertThatThrownBy(() -> writer.markTimedOutFromRunning(timedOutFromRunning(jobId)))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("outbox unavailable");

        assertThat(snapshot(jobId)).isEqualTo(before);
        assertThat(executionStatus(jobId)).isEqualTo("RUNNING");
        assertThat(outboxStatuses(jobId)).isEmpty();
    }

    @Test
    void aFailingOutboxWriteLeavesTheDispatchedJobAndTheExecutionUntouched() {
        final long jobId = insertJob("DISPATCHED", "QUEUED");
        final String before = snapshot(jobId);
        failOutboxInserts();

        assertThatThrownBy(() -> writer.markInfraFailedFromDispatched(infraFailedFromDispatched(jobId)))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("outbox unavailable");

        assertThat(snapshot(jobId)).isEqualTo(before);
        assertThat(executionStatus(jobId)).isEqualTo("QUEUED");
        assertThat(outboxStatuses(jobId)).isEmpty();
    }

    /** Every guarded UPDATE of the job lifecycle except the explicit re-run, which may leave a terminal state. */
    private Map<String, IntSupplier> guardedTransitions(final long jobId) {
        final Map<String, IntSupplier> transitions = new LinkedHashMap<>();
        transitions.put("markDispatched", () -> repository.markDispatched(
                jobId, new byte[] {1}, new byte[] {2}, "{}", null, 1L, RUN, WHEN));
        transitions.put("claimDispatched", () -> repository.claimDispatched(jobId, RUN, 1, WHEN, null));
        transitions.put("acceptResult", () -> repository.acceptResult(
                jobId, RUN, "{}", BigDecimal.ONE, BigDecimal.TEN, WHEN));
        transitions.put("retryInfraError", () -> repository.retryInfraError(jobId, RUN));
        transitions.put("markInfraFailed", () -> repository.markInfraFailed(jobId, WHEN, "x"));
        transitions.put("markInfraFailedFromDispatched",
                () -> repository.markInfraFailedFromDispatched(jobId, WHEN, "x"));
        transitions.put("markTimedOutFromRunning", () -> repository.markTimedOutFromRunning(jobId, WHEN, "x"));
        transitions.put("redispatchFromDispatched", () -> repository.redispatchFromDispatched(jobId));
        transitions.put("redispatchFromPending", () -> repository.redispatchFromPending(jobId));
        transitions.put("incrementRetryCount", () -> repository.incrementRetryCount(jobId, 1_000L));
        transitions.put("incrementDispatchRetryCount", () -> repository.incrementDispatchRetryCount(jobId, 1_000L));
        transitions.put("parkPendingJob", () -> repository.parkPendingJob(jobId, 1_000L));
        return transitions;
    }

    private boolean accept(final long jobId, final String runId) {
        try {
            service.acceptResult(jobId, runId, COMPLETED_RESULT, new BigDecimal("8"), new BigDecimal("10"));
            return true;
        } catch (StaleClaimException rejected) {
            return false;
        }
    }

    private static List<BooleanSupplier> copies(final int count, final BooleanSupplier attempt) {
        return java.util.Collections.nCopies(count, attempt);
    }

    /** Starts every attempt on the same barrier and returns what each one reported. */
    private static List<Boolean> race(final List<BooleanSupplier> attempts) throws Exception {
        final CyclicBarrier startLine = new CyclicBarrier(attempts.size());
        final ExecutorService pool = Executors.newFixedThreadPool(attempts.size());
        try {
            final List<Future<Boolean>> pending = new ArrayList<>();
            for (BooleanSupplier attempt : attempts) {
                pending.add(pool.submit(() -> {
                    startLine.await(10, TimeUnit.SECONDS);
                    return attempt.getAsBoolean();
                }));
            }
            final List<Boolean> outcomes = new ArrayList<>();
            for (Future<Boolean> one : pending) {
                outcomes.add(one.get(30, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    private void failOutboxInserts() {
        jdbcTemplate.execute("CREATE OR REPLACE FUNCTION reject_outbox_insert() RETURNS trigger AS $$ "
                + "BEGIN RAISE EXCEPTION 'outbox unavailable'; END $$ LANGUAGE plpgsql");
        jdbcTemplate.execute("CREATE TRIGGER reject_outbox BEFORE INSERT ON outbox_messages "
                + "FOR EACH ROW EXECUTE FUNCTION reject_outbox_insert()");
    }

    private static GradingJob timedOutFromRunning(final long jobId) {
        final GradingJob job = GradingJob.running(jobId, UUID.randomUUID(), WHEN);
        job.markTimedOut(WHEN);
        return job;
    }

    private static GradingJob infraFailedFromDispatched(final long jobId) {
        final GradingJob job = GradingJob.dispatched(jobId, UUID.randomUUID(), WHEN);
        job.markInfraFailed(WHEN);
        return job;
    }

    private static GradingJob redispatched(final long jobId) {
        final GradingJob job = GradingJob.dispatched(jobId, UUID.randomUUID(), WHEN);
        job.markRedispatched();
        return job;
    }

    private long insertJob(final String jobState, final String executionStatus) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, status) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', 'student-1', 'course-1', ?, ?)",
                executionId, "key-" + executionId, executionStatus);
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, claimed_run_id, "
                        + "claimed_run_attempt, claimed_at, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', 'java21-junit', ?, "
                        + "CASE WHEN ? = 'DISPATCHED' THEN NULL ELSE ? END, 1, now(), 1)",
                executionId, "attempt-" + executionId, SHA, SHA, jobState, jobState, RUN);
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?", Long.class, executionId);
    }

    private Map<String, Object> row(final long jobId) {
        return jdbcTemplate.queryForMap("SELECT * FROM grading_job WHERE job_id = ?", jobId);
    }

    private String snapshot(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT to_jsonb(g)::text FROM grading_job g WHERE job_id = ?", String.class, jobId);
    }

    private String executionStatus(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT e.status FROM executions e JOIN grading_job j ON j.execution_id = e.id "
                        + "WHERE j.job_id = ?", String.class, jobId);
    }

    private List<String> outboxStatuses(final long jobId) {
        return jdbcTemplate.queryForList(
                "SELECT o.payload -> 'data' ->> 'status' FROM outbox_messages o "
                        + "JOIN grading_job j ON j.execution_id = o.aggregate_id WHERE j.job_id = ?",
                String.class, jobId);
    }
}
