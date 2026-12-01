package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository;
import ar.edu.utn.frc.tup.p4.grading.domain.StaleClaimException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * HU-2.1-T2/T3 against real PostgreSQL (Testcontainers), the "Pruebas
 * primero" section of E2: state guards, the race of two acceptances (CA3)
 * and the claim of another run (CA4). H2 cannot prove any of this — it has
 * no {@code jsonb}, no row locks under READ COMMITTED and no column-level
 * grants — so the database engine itself is part of the contract.
 *
 * <p>The domain table of allowed transitions is pinned by
 * {@code GradingJobTest}; here the subject is the SQL guard of
 * {@link GradingJobService}: one UPDATE, one winner.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GradingJobAcceptanceIntegrationTest extends AbstractPostgresMigrationTest {

    /** Any 40-hex sha; the input validators live in HU-1.1, not here. */
    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    /** The run that claimed the job in every happy-path test. */
    private static final String CLAIMED_RUN = "run-123";

    private static final String RESULT_A = "{\"winner\":\"a\"}";
    private static final String RESULT_B = "{\"winner\":\"b\"}";

    private static final String CHECK_VIOLATION = "23514";

    @Autowired
    private GradingJobService service;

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

    @Test
    void acceptsTheResultOfTheClaimingRunAndCompletesTheJob() {
        long jobId = insertClaimedJob(CLAIMED_RUN);

        service.acceptResult(jobId, CLAIMED_RUN, RESULT_A, new BigDecimal("8"),
                new BigDecimal("10"));

        assertThat(stateOf(jobId)).isEqualTo("COMPLETED");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_job WHERE job_id = ? AND result = ?::jsonb",
                Long.class, jobId, RESULT_A)).isEqualTo(1L);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT score_earned FROM grading_job WHERE job_id = ?",
                BigDecimal.class, jobId)).isEqualByComparingTo("8");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT completed_at FROM grading_job WHERE job_id = ?",
                Timestamp.class, jobId)).isNotNull();
    }

    @Test
    void theRepositoryAcceptsTheResultWithoutAnOuterTransaction() {
        // #466: like its @Modifying siblings, acceptResult opens its own
        // transaction; called bare it must not need the service's one.
        long jobId = insertClaimedJob(CLAIMED_RUN);

        int affected = repository.acceptResult(jobId, CLAIMED_RUN, RESULT_A,
                new BigDecimal("8"), new BigDecimal("10"), Instant.now());

        assertThat(affected).isEqualTo(1);
        assertThat(stateOf(jobId)).isEqualTo("COMPLETED");
    }

    @ParameterizedTest
    @CsvSource({"COMPLETED,COMPLETED", "TIMEOUT,TIMEOUT", "OOM,MEMORY_LIMIT",
            "INFRA_ERROR,INTERNAL_ERROR", "weird,INTERNAL_ERROR"})
    void acceptingAResultClosesTheExecutionWithTheStatusTheAgentReported(
            final String reported, final String expected) {
        long jobId = insertClaimedJob(CLAIMED_RUN);
        UUID executionId = insertExecutionOf(jobId, "RUNNING");

        service.acceptResult(jobId, CLAIMED_RUN, "{\"status\":\"" + reported + "\"}",
                new BigDecimal("8"), new BigDecimal("10"));

        assertThat(executionStatus(executionId)).isEqualTo(expected);
    }

    @Test
    void acceptingAResultWithoutAStatusClosesTheExecutionAsInternalError() {
        long jobId = insertClaimedJob(CLAIMED_RUN);
        UUID executionId = insertExecutionOf(jobId, "QUEUED");

        service.acceptResult(jobId, CLAIMED_RUN, RESULT_A, new BigDecimal("8"), new BigDecimal("10"));

        assertThat(executionStatus(executionId)).isEqualTo("INTERNAL_ERROR");
    }

    @Test
    void acceptingAResultDoesNotOverwriteAnAlreadyTerminalExecution() {
        long jobId = insertClaimedJob(CLAIMED_RUN);
        UUID executionId = insertExecutionOf(jobId, "TIMEOUT");

        service.acceptResult(jobId, CLAIMED_RUN, "{\"status\":\"COMPLETED\"}",
                new BigDecimal("8"), new BigDecimal("10"));

        assertThat(stateOf(jobId)).isEqualTo("COMPLETED");
        assertThat(executionStatus(executionId)).isEqualTo("TIMEOUT");
    }

    @Test
    void aRejectedAcceptanceLeavesTheExecutionAlone() {
        long jobId = insertClaimedJob(CLAIMED_RUN);
        UUID executionId = insertExecutionOf(jobId, "RUNNING");

        assertThatThrownBy(() -> service.acceptResult(jobId, "another-run", RESULT_A,
                new BigDecimal("8"), new BigDecimal("10")))
                .isInstanceOf(StaleClaimException.class);

        assertThat(executionStatus(executionId)).isEqualTo("RUNNING");
    }

    @Test
    void rejectsTheSecondAcceptanceOfTheSameJob() {
        long jobId = insertClaimedJob(CLAIMED_RUN);
        service.acceptResult(jobId, CLAIMED_RUN, RESULT_A, new BigDecimal("8"),
                new BigDecimal("10"));

        assertThatThrownBy(() -> service.acceptResult(jobId, CLAIMED_RUN, RESULT_B,
                new BigDecimal("1"), new BigDecimal("10")))
                .isInstanceOf(StaleClaimException.class);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_job WHERE job_id = ? AND result = ?::jsonb",
                Long.class, jobId, RESULT_A)).isEqualTo(1L);
    }

    @Test
    void rejectsAResultFromARunThatNeverClaimedTheJob() {
        long jobId = insertClaimedJob(CLAIMED_RUN);

        assertThatThrownBy(() -> service.acceptResult(jobId, "another-run", RESULT_A,
                new BigDecimal("8"), new BigDecimal("10")))
                .isInstanceOf(StaleClaimException.class);

        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
    }

    @Test
    void rejectsAnAcceptanceWhileTheJobIsNotRunning() {
        long jobId = insertJob("DISPATCHED", null);

        assertThatThrownBy(() -> service.acceptResult(jobId, CLAIMED_RUN, RESULT_A,
                new BigDecimal("8"), new BigDecimal("10")))
                .isInstanceOf(StaleClaimException.class);

        assertThat(stateOf(jobId)).isEqualTo("DISPATCHED");
    }

    @Test
    void onlyOneOfTwoSimultaneousAcceptancesWins() throws Exception {
        long jobId = insertClaimedJob(CLAIMED_RUN);
        int threads = 2;
        CyclicBarrier startLine = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);

        try {
            Future<Boolean> first = pool.submit(() -> acceptFrom(startLine, jobId, RESULT_A));
            Future<Boolean> second = pool.submit(() -> acceptFrom(startLine, jobId, RESULT_B));

            int winners = 0;
            for (Future<Boolean> attempt : java.util.List.of(first, second)) {
                if (attempt.get(30, TimeUnit.SECONDS)) {
                    winners++;
                }
            }

            assertThat(winners).isEqualTo(1);
            assertThat(stateOf(jobId)).isEqualTo("COMPLETED");
            // The stored result belongs to exactly one of the two attempts:
            // jsonb equality ignores the whitespace the ::text output adds.
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM grading_job WHERE job_id = ? "
                            + "AND (result = ?::jsonb OR result = ?::jsonb)",
                    Long.class, jobId, RESULT_A, RESULT_B)).isEqualTo(1L);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void stateCheckConstraintRejectsAValueOutsideTheSixStates() {
        assertThatThrownBy(() -> insertJob("HACKED", null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlStateOf(ex)).isEqualTo(CHECK_VIOLATION));
    }

    private boolean acceptFrom(final CyclicBarrier startLine, final long jobId,
            final String result) {
        try {
            startLine.await(10, TimeUnit.SECONDS);
        } catch (Exception ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
        try {
            service.acceptResult(jobId, CLAIMED_RUN, result, new BigDecimal("8"),
                    new BigDecimal("10"));
            return true;
        } catch (StaleClaimException rejected) {
            return false;
        }
    }

    private long insertClaimedJob(final String claimedRunId) {
        return insertJob("RUNNING", claimedRunId);
    }

    private long insertJob(final String state, final String claimedRunId) {
        UUID executionId = UUID.randomUUID();
        // attempt_id único por fila: V17 indexa (attempt_id, source_sha) y dos jobs
        // de la misma pareja violan el invariante de idempotencia de HU-1.1-T4.
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, claimed_run_id, "
                        + "claimed_run_attempt, claimed_at, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', ?, ?, ?, ?, 1)",
                executionId, "attempt-" + executionId, SHA, SHA, state, claimedRunId,
                claimedRunId == null ? null : 1,
                claimedRunId == null ? null : Timestamp.from(Instant.now()));
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?::uuid",
                Long.class, executionId);
    }

    private UUID insertExecutionOf(final long jobId, final String status) {
        UUID executionId = jdbcTemplate.queryForObject(
                "SELECT execution_id FROM grading_job WHERE job_id = ?", UUID.class, jobId);
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, status) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', 'student-1', 'course-1', ?, ?)",
                executionId, "key-" + executionId, status);
        return executionId;
    }

    private String executionStatus(final UUID executionId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM executions WHERE id = ?", String.class, executionId);
    }

    private String stateOf(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT state FROM grading_job WHERE job_id = ?", String.class, jobId);
    }

    private static String sqlStateOf(final Throwable ex) {
        Throwable current = ex;
        while (current != null) {
            if (current instanceof SQLException sqlEx) {
                return sqlEx.getSQLState();
            }
            current = current.getCause();
        }
        return null;
    }
}
