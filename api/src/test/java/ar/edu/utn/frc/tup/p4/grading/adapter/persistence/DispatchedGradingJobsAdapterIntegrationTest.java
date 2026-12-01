package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchedGradingJobs;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU-2.4-T1 against real PostgreSQL: the read adapter returns stale DISPATCHED
 * rows of {@code grading_job} in FIFO order, bounded by the batch size.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DispatchedGradingJobsAdapterIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final int BATCH = 10;
    private static final Instant NOW = Instant.parse("2026-10-09T12:00:00Z");
    private static final Instant THRESHOLD = NOW.minusSeconds(180); // 3 minutes ago

    @Autowired
    private DispatchedGradingJobs dispatchedJobs;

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
    void cleanTable() {
        jdbcTemplate.update("DELETE FROM grading_job");
    }

    @Test
    void returnsOnlyDispatchedJobsOlderThanThreshold() {
        final long staleDispatched = insertJob("DISPATCHED", THRESHOLD.minusSeconds(10));
        insertJob("DISPATCHED", THRESHOLD.plusSeconds(10));
        insertJob("PENDING", THRESHOLD.minusSeconds(10));
        insertJob("RUNNING", THRESHOLD.minusSeconds(10));
        insertJob("COMPLETED", THRESHOLD.minusSeconds(10));

        final List<GradingJob> result = dispatchedJobs.fetchStaleDispatched(THRESHOLD, BATCH);

        assertThat(result).extracting(GradingJob::getJobId).containsExactly(staleDispatched);
        assertThat(result.get(0).getState()).isEqualTo(GradingJobState.DISPATCHED);
    }

    @Test
    void returnsJobsInFifoOrderByJobId() {
        final long first = insertJob("DISPATCHED", THRESHOLD.minusSeconds(30));
        final long second = insertJob("DISPATCHED", THRESHOLD.minusSeconds(20));
        final long third = insertJob("DISPATCHED", THRESHOLD.minusSeconds(10));

        assertThat(dispatchedJobs.fetchStaleDispatched(THRESHOLD, BATCH))
                .extracting(GradingJob::getJobId)
                .containsExactly(first, second, third);
    }

    @Test
    void respectsTheBatchSize() {
        final long first = insertJob("DISPATCHED", THRESHOLD.minusSeconds(30));
        final long second = insertJob("DISPATCHED", THRESHOLD.minusSeconds(20));
        insertJob("DISPATCHED", THRESHOLD.minusSeconds(10));

        assertThat(dispatchedJobs.fetchStaleDispatched(THRESHOLD, 2))
                .extracting(GradingJob::getJobId)
                .containsExactly(first, second);
    }

    @Test
    void returnsAnEmptyListWhenNothingIsStale() {
        insertJob("DISPATCHED", THRESHOLD.plusSeconds(30));

        assertThat(dispatchedJobs.fetchStaleDispatched(THRESHOLD, BATCH)).isNotNull().isEmpty();
    }

    @Test
    void mapsJobIdAndExecutionIdAndDispatchedAt() {
        final UUID executionId = UUID.randomUUID();
        final Instant dispatchedAt = THRESHOLD.minusSeconds(60);
        final long jobId = insertJob("DISPATCHED", dispatchedAt, executionId);

        final GradingJob job = dispatchedJobs.fetchStaleDispatched(THRESHOLD, BATCH).get(0);

        assertThat(job.getJobId()).isEqualTo(jobId);
        assertThat(job.getExecutionId()).isEqualTo(executionId);
        assertThat(job.getDispatchedAt()).isEqualTo(dispatchedAt);
        assertThat(job.getState()).isEqualTo(GradingJobState.DISPATCHED);
    }

    @Test
    void mapsTheRedispatchCountSoTheStepKnowsTheSwitchWasSpent() {
        final long jobId = insertJob("DISPATCHED", THRESHOLD.minusSeconds(60));
        jdbcTemplate.update("UPDATE grading_job SET redispatch_count = 1 WHERE job_id = ?", jobId);

        final GradingJob job = dispatchedJobs.fetchStaleDispatched(THRESHOLD, BATCH).get(0);

        assertThat(job.getRedispatchCount()).isEqualTo(1);
    }

    @Test
    void twoConcurrentSweepsNeverTransitionTheSameJobTwice() throws Exception {
        // #463: the read is a candidate list, not a lock; overlapping sweeps
        // may list the same rows and the guarded UPDATE picks one winner.
        final List<Long> jobIds = List.of(
                insertJob("DISPATCHED", THRESHOLD.minusSeconds(30)),
                insertJob("DISPATCHED", THRESHOLD.minusSeconds(20)),
                insertJob("DISPATCHED", THRESHOLD.minusSeconds(10)));
        final CyclicBarrier listed = new CyclicBarrier(2);
        final ExecutorService pool = Executors.newFixedThreadPool(2);

        try {
            final Future<List<Long>> first = pool.submit(() -> sweepFrom(listed));
            final Future<List<Long>> second = pool.submit(() -> sweepFrom(listed));
            final List<Long> won = new ArrayList<>(first.get(30, TimeUnit.SECONDS));
            won.addAll(second.get(30, TimeUnit.SECONDS));

            assertThat(won).containsExactlyInAnyOrderElementsOf(jobIds);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM grading_job WHERE state = 'INFRA_FAILED'", Long.class))
                    .isEqualTo(3L);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theOldestDispatchedInstantIgnoresOtherStates() {
        insertJob("DISPATCHED", THRESHOLD.minusSeconds(10));
        final Instant oldest = THRESHOLD.minusSeconds(90);
        insertJob("DISPATCHED", oldest);
        insertJob("PENDING", THRESHOLD.minusSeconds(500));
        insertJob("RUNNING", THRESHOLD.minusSeconds(500));

        assertThat(repository.findOldestDispatchedAt()).contains(oldest);
    }

    // Both sweeps list before either writes, so both lists hold the same rows.
    private List<Long> sweepFrom(final CyclicBarrier listed) throws Exception {
        final List<GradingJob> stale = dispatchedJobs.fetchStaleDispatched(THRESHOLD, BATCH);
        assertThat(stale).hasSize(3);
        listed.await(10, TimeUnit.SECONDS);
        final List<Long> won = new ArrayList<>();
        for (final GradingJob job : stale) {
            job.markInfraFailed(NOW);
            if (writer.markInfraFailedFromDispatched(job)) {
                won.add(job.getJobId());
            }
        }
        return won;
    }

    private long insertJob(final String state, final Instant dispatchedAt) {
        return insertJob(state, dispatchedAt, UUID.randomUUID());
    }

    private long insertJob(final String state, final Instant dispatchedAt, final UUID executionId) {
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, dispatched_at, "
                        + "pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', ?, ?, 1)",
                executionId, UUID.randomUUID().toString(), SHA, SHA, state, dispatchedAt != null ? Timestamp.from(dispatchedAt) : null);
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?::uuid",
                Long.class, executionId);
    }
}
