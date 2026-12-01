package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.adapter.FakeGradingPipeline;
import ar.edu.utn.frc.tup.p4.grading.domain.DispatchRecord;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PendingGradingJobs;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDownloadException;
import ar.edu.utn.frc.tup.p4.grading.usecase.PendingJobStep;
import ar.edu.utn.frc.tup.p4.grading.usecase.PipelineRouter;
import ar.edu.utn.frc.tup.p4.grading.usecase.PipelineTargetResolver;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloader;
import ar.edu.utn.frc.tup.p4.grading.usecase.TestTarballs;
import ar.edu.utn.frc.tup.p4.grading.usecase.RetryConfig;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobOutcomePorts;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobRetryPolicies;
import ar.edu.utn.frc.tup.p4.grading.usecase.RetryPolicy;
import java.time.Clock;
import java.time.Duration;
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

/**
 * HU-2.3-T3 against real PostgreSQL: the write port moves a PENDING job in
 * one guarded UPDATE and never touches a job that already left PENDING.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GradingJobWriterAdapterIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final Instant WHEN = Instant.parse("2026-10-08T12:00:00Z");
    private static final String CONFIG = "{\"profile\":\"java21-junit\"}";

    @Autowired
    private GradingJobWriter writer;

    @Autowired
    private PendingGradingJobs pendingJobs;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private GradingJobRepository repository;

    @Autowired
    private PipelineTargets pipelineTargets;

    @Autowired
    private PipelineTargetResolver targetResolver;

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
        jdbcTemplate.update("DELETE FROM outbox_messages");
        jdbcTemplate.update("DELETE FROM grading_job");
        jdbcTemplate.update("DELETE FROM executions");
    }

    private static DispatchRecord record(final String runId) {
        return new DispatchRecord(new byte[] {1, 2}, new byte[] {3}, CONFIG, 1L, runId);
    }

    private static GradingJob dispatched(final long jobId) {
        final GradingJob job = GradingJob.pending(jobId, UUID.randomUUID());
        job.markDispatched(WHEN);
        return job;
    }

    private static GradingJob infraFailed(final long jobId) {
        final GradingJob job = GradingJob.pending(jobId, UUID.randomUUID());
        job.markInfraFailed(WHEN);
        return job;
    }

    private static GradingJob infraFailedWithDetail(final long jobId, final String detail) {
        final GradingJob job = GradingJob.pending(jobId, UUID.randomUUID());
        job.markInfraFailed(WHEN, null, detail);
        return job;
    }

    private static GradingJob infraFailedFromDispatchedWithDetail(final long jobId, final String detail) {
        final GradingJob job = GradingJob.dispatched(jobId, UUID.randomUUID(), WHEN);
        job.markInfraFailed(WHEN, null, detail);
        return job;
    }

    private static GradingJob infraFailedFromDispatched(final long jobId) {
        final GradingJob job = GradingJob.dispatched(jobId, UUID.randomUUID(), WHEN);
        job.markInfraFailed(WHEN);
        return job;
    }

    private static GradingJob timedOutFromRunning(final long jobId) {
        final GradingJob job = GradingJob.running(jobId, UUID.randomUUID(), WHEN);
        job.markTimedOut(WHEN);
        return job;
    }

    @Test
    void markDispatchedStoresStateMaterialConfigAndReceiptInOneStep() {
        final long jobId = insertJob("PENDING");

        final boolean won = writer.markDispatched(dispatched(jobId), record("run-9"));

        assertThat(won).isTrue();
        final Map<String, Object> row = row(jobId);
        assertThat(row).containsEntry("state", "DISPATCHED")
                .containsEntry("executor_kind", "GITHUB_ACTIONS")
                .containsEntry("workflow_run_id", "run-9");
        assertThat((byte[]) row.get("source_tarball")).containsExactly(1, 2);
        assertThat((byte[]) row.get("tests_tarball")).containsExactly(3);
        assertThat(row.get("grading_config").toString()).contains("java21-junit");
        assertThat(row.get("dispatched_at")).isNotNull();
    }

    @Test
    void markDispatchedStoresTheTargetAndDerivesTheExecutorKind() {
        final long jobId = insertJob("PENDING");
        jdbcTemplate.update(
                "INSERT INTO pipeline_target (name, kind, repo, workflow, ref, base_url, credential_ref, "
                        + "active, is_default) VALUES ('Jenkins (test)', 'JENKINS', 'jenkins/grade', "
                        + "'grade', 'main', 'http://jenkins.invalid', 'env:JENKINS_TOKEN', TRUE, FALSE)");
        final Long jenkinsTargetId = jdbcTemplate.queryForObject(
                "SELECT id FROM pipeline_target WHERE name = 'Jenkins (test)'", Long.class);

        final boolean won = writer.markDispatched(dispatched(jobId),
                new DispatchRecord(new byte[] {1}, new byte[] {2}, CONFIG, jenkinsTargetId, "run-7"));

        assertThat(won).isTrue();
        final Map<String, Object> row = row(jobId);
        assertThat(row).containsEntry("pipeline_target_id", jenkinsTargetId)
                .containsEntry("executor_kind", "JENKINS")
                .containsEntry("workflow_run_id", "run-7");
    }

    @Test
    void aNullReceiptIdIsStoredAsNull() {
        final long jobId = insertJob("PENDING");

        assertThat(writer.markDispatched(dispatched(jobId), record(null))).isTrue();

        assertThat(row(jobId)).containsEntry("workflow_run_id", null).containsEntry("state", "DISPATCHED");
    }

    @Test
    void aSecondDispatchWriteLosesAndChangesNothing() {
        final long jobId = insertJob("PENDING");
        writer.markDispatched(dispatched(jobId), record("run-1"));

        final boolean won = writer.markDispatched(dispatched(jobId), record("run-2"));

        assertThat(won).isFalse();
        assertThat(row(jobId)).containsEntry("workflow_run_id", "run-1");
    }

    @Test
    void markInfraFailedPersistsTheFailureDetail() {
        final long jobId = insertJob("PENDING");

        assertThat(writer.markInfraFailed(infraFailedWithDetail(jobId, "download rejected: HTTP 403"))).isTrue();

        assertThat(row(jobId)).containsEntry("failure_detail", "download rejected: HTTP 403");
    }

    @Test
    void markInfraFailedFromDispatchedPersistsTheFailureDetail() {
        final long jobId = insertJob("DISPATCHED");

        assertThat(writer.markInfraFailedFromDispatched(infraFailedFromDispatchedWithDetail(jobId, "gave up")))
                .isTrue();

        assertThat(row(jobId)).containsEntry("failure_detail", "gave up");
    }

    @Test
    void markInfraFailedWithoutADetailStoresNull() {
        final long jobId = insertJob("PENDING");

        assertThat(writer.markInfraFailed(infraFailed(jobId))).isTrue();

        assertThat(row(jobId).get("failure_detail")).isNull();
    }

    @Test
    void aRegradeClearsTheFailureDetail() {
        final long jobId = insertJob("PENDING");
        final UUID executionId = executionIdOf(jobId);
        insertExecution(executionId, "QUEUED");
        assertThat(writer.markInfraFailed(infraFailedWithDetail(jobId, "gave up"))).isTrue();
        assertThat(row(jobId)).containsEntry("failure_detail", "gave up");

        assertThat(repository.regradeInternalError(executionId)).isEqualTo(1);

        assertThat(row(jobId)).containsEntry("state", "PENDING");
        assertThat(row(jobId).get("failure_detail")).isNull();
    }

    @Test
    void markInfraFailedMovesAPendingJobAndSetsCompletedAt() {
        final long jobId = insertJob("PENDING");

        assertThat(writer.markInfraFailed(infraFailed(jobId))).isTrue();

        assertThat(row(jobId)).containsEntry("state", "INFRA_FAILED");
        assertThat(row(jobId).get("completed_at")).isNotNull();
    }

    @Test
    void markInfraFailedDoesNotTouchAJobThatLeftPending() {
        final long jobId = insertJob("RUNNING");

        assertThat(writer.markInfraFailed(infraFailed(jobId))).isFalse();

        assertThat(row(jobId)).containsEntry("state", "RUNNING");
    }

    @Test
    void markInfraFailedClosesTheLinkedExecutionAsInternalError() {
        final long jobId = insertJob("PENDING");
        final UUID executionId = executionIdOf(jobId);
        insertExecution(executionId, "QUEUED");

        assertThat(writer.markInfraFailed(infraFailed(jobId))).isTrue();

        assertThat(executionStatus(executionId)).isEqualTo("INTERNAL_ERROR");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT updated_at > created_at FROM executions WHERE id = ?", Boolean.class, executionId))
                .isTrue();
    }

    @Test
    void markInfraFailedLeavesAnAlreadyTerminalExecutionAlone() {
        final long jobId = insertJob("PENDING");
        final UUID executionId = executionIdOf(jobId);
        insertExecution(executionId, "COMPLETED");

        assertThat(writer.markInfraFailed(infraFailed(jobId))).isTrue();

        assertThat(executionStatus(executionId)).isEqualTo("COMPLETED");
    }

    @Test
    void markInfraFailedLeavesTheExecutionAloneWhenTheJobLeftPending() {
        final long jobId = insertJob("RUNNING");
        final UUID executionId = executionIdOf(jobId);
        insertExecution(executionId, "RUNNING");

        assertThat(writer.markInfraFailed(infraFailed(jobId))).isFalse();

        assertThat(executionStatus(executionId)).isEqualTo("RUNNING");
    }

    @Test
    void markInfraFailedWithoutAnExecutionRowStillMovesTheJob() {
        final long jobId = insertJob("PENDING");

        assertThat(writer.markInfraFailed(infraFailed(jobId))).isTrue();

        assertThat(row(jobId)).containsEntry("state", "INFRA_FAILED");
    }

    @Test
    void markInfraFailedFromDispatchedMovesADispatchedJobAndSetsCompletedAt() {
        final long jobId = insertJob("DISPATCHED");

        assertThat(writer.markInfraFailedFromDispatched(infraFailedFromDispatched(jobId))).isTrue();

        assertThat(row(jobId)).containsEntry("state", "INFRA_FAILED");
        assertThat(row(jobId).get("completed_at")).isNotNull();
    }

    @Test
    void markInfraFailedFromDispatchedDoesNotTouchAJobThatLeftDispatched() {
        final long jobId = insertJob("RUNNING");

        assertThat(writer.markInfraFailedFromDispatched(infraFailedFromDispatched(jobId))).isFalse();

        assertThat(row(jobId)).containsEntry("state", "RUNNING");
    }

    @Test
    void markInfraFailedFromDispatchedClosesTheLinkedExecutionAsInternalError() {
        final long jobId = insertJob("DISPATCHED");
        final UUID executionId = executionIdOf(jobId);
        insertExecution(executionId, "QUEUED");

        assertThat(writer.markInfraFailedFromDispatched(infraFailedFromDispatched(jobId))).isTrue();

        assertThat(executionStatus(executionId)).isEqualTo("INTERNAL_ERROR");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT updated_at > created_at FROM executions WHERE id = ?", Boolean.class, executionId))
                .isTrue();
    }

    @Test
    void markInfraFailedFromDispatchedLeavesAnAlreadyTerminalExecutionAlone() {
        final long jobId = insertJob("DISPATCHED");
        final UUID executionId = executionIdOf(jobId);
        insertExecution(executionId, "COMPLETED");

        assertThat(writer.markInfraFailedFromDispatched(infraFailedFromDispatched(jobId))).isTrue();

        assertThat(executionStatus(executionId)).isEqualTo("COMPLETED");
    }

    @Test
    void markInfraFailedFromDispatchedLeavesTheExecutionAloneWhenTheJobLeftDispatched() {
        final long jobId = insertJob("RUNNING");
        final UUID executionId = executionIdOf(jobId);
        insertExecution(executionId, "RUNNING");

        assertThat(writer.markInfraFailedFromDispatched(infraFailedFromDispatched(jobId))).isFalse();

        assertThat(executionStatus(executionId)).isEqualTo("RUNNING");
    }

    @Test
    void markInfraFailedFromDispatchedWithoutAnExecutionRowStillMovesTheJob() {
        final long jobId = insertJob("DISPATCHED");

        assertThat(writer.markInfraFailedFromDispatched(infraFailedFromDispatched(jobId))).isTrue();

        assertThat(row(jobId)).containsEntry("state", "INFRA_FAILED");
    }

    @Test
    void markTimedOutFromRunningMovesARunningJobAndSetsCompletedAt() {
        final long jobId = insertJob("RUNNING");

        assertThat(writer.markTimedOutFromRunning(timedOutFromRunning(jobId))).isTrue();

        assertThat(row(jobId)).containsEntry("state", "TIMED_OUT");
        assertThat(row(jobId).get("completed_at")).isNotNull();
    }

    @Test
    void markTimedOutFromRunningDoesNotTouchAJobThatLeftRunning() {
        final long jobId = insertJob("COMPLETED");

        assertThat(writer.markTimedOutFromRunning(timedOutFromRunning(jobId))).isFalse();

        assertThat(row(jobId)).containsEntry("state", "COMPLETED");
    }

    @Test
    void markTimedOutFromRunningClosesTheLinkedExecutionAsInternalError() {
        final long jobId = insertJob("RUNNING");
        final UUID executionId = executionIdOf(jobId);
        insertExecution(executionId, "RUNNING");

        assertThat(writer.markTimedOutFromRunning(timedOutFromRunning(jobId))).isTrue();

        assertThat(executionStatus(executionId)).isEqualTo("INTERNAL_ERROR");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT updated_at > created_at FROM executions WHERE id = ?", Boolean.class, executionId))
                .isTrue();
    }

    @Test
    void markTimedOutFromRunningLeavesAnAlreadyTerminalExecutionAlone() {
        final long jobId = insertJob("RUNNING");
        final UUID executionId = executionIdOf(jobId);
        insertExecution(executionId, "COMPLETED");

        assertThat(writer.markTimedOutFromRunning(timedOutFromRunning(jobId))).isTrue();

        assertThat(executionStatus(executionId)).isEqualTo("COMPLETED");
    }

    @Test
    void markTimedOutFromRunningLeavesTheExecutionAloneWhenTheJobLeftRunning() {
        final long jobId = insertJob("COMPLETED");
        final UUID executionId = executionIdOf(jobId);
        insertExecution(executionId, "COMPLETED");

        assertThat(writer.markTimedOutFromRunning(timedOutFromRunning(jobId))).isFalse();

        assertThat(executionStatus(executionId)).isEqualTo("COMPLETED");
    }

    @Test
    void markTimedOutFromRunningWithoutAnExecutionRowStillMovesTheJob() {
        final long jobId = insertJob("RUNNING");

        assertThat(writer.markTimedOutFromRunning(timedOutFromRunning(jobId))).isTrue();

        assertThat(row(jobId)).containsEntry("state", "TIMED_OUT");
    }

    @Test
    void incrementRetryCountAddsOneToAPendingJobAndKeepsItPending() {
        final long jobId = insertJob("PENDING");

        assertThat(writer.incrementRetryCount(GradingJob.pending(jobId, UUID.randomUUID()), Duration.ZERO)).isTrue();
        assertThat(writer.incrementRetryCount(GradingJob.pending(jobId, UUID.randomUUID()), Duration.ZERO)).isTrue();

        assertThat(row(jobId)).containsEntry("state", "PENDING").containsEntry("retry_count", 2);
    }

    @Test
    void incrementRetryCountDoesNotTouchAJobThatLeftPending() {
        final long jobId = insertJob("RUNNING");

        assertThat(writer.incrementRetryCount(GradingJob.pending(jobId, UUID.randomUUID()), Duration.ZERO)).isFalse();

        assertThat(row(jobId)).containsEntry("retry_count", 0);
    }

    @Test
    void incrementRetryCountParksThePendingJobForTheWait() {
        final long jobId = insertJob("PENDING");
        final Instant before = Instant.now();

        assertThat(writer.incrementRetryCount(GradingJob.pending(jobId, UUID.randomUUID()),
                Duration.ofSeconds(30))).isTrue();

        assertThat(row(jobId)).containsEntry("retry_count", 1).containsEntry("dispatch_retry_count", 0);
        assertThat(nextRetryAt(jobId)).isBetween(before.plusSeconds(20), before.plusSeconds(40));
    }

    // The wait starts when the attempt is counted, not at the transaction start:
    // a slow dispatch (HTTP timeout) must not eat the backoff.
    @Test
    void theParkIsMeasuredFromTheIncrementNotFromTheTransactionStart() {
        final long jobId = insertJob("PENDING");
        final Instant before = Instant.now();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.execute("SELECT pg_sleep(2)");
            writer.incrementDispatchRetryCount(GradingJob.pending(jobId, UUID.randomUUID()), Duration.ofSeconds(1));
        });

        assertThat(nextRetryAt(jobId)).isAfter(before.plusMillis(2500));
    }

    @Test
    void incrementDispatchRetryCountCountsOnlyTheDispatchAndParksTheJob() {
        final long jobId = insertJob("PENDING");
        final Instant before = Instant.now();

        assertThat(writer.incrementDispatchRetryCount(GradingJob.pending(jobId, UUID.randomUUID()),
                Duration.ofSeconds(30))).isTrue();
        assertThat(writer.incrementDispatchRetryCount(GradingJob.pending(jobId, UUID.randomUUID()),
                Duration.ofSeconds(30))).isTrue();

        assertThat(row(jobId)).containsEntry("state", "PENDING")
                .containsEntry("dispatch_retry_count", 2).containsEntry("retry_count", 0);
        assertThat(nextRetryAt(jobId)).isBetween(before.plusSeconds(20), before.plusSeconds(40));
    }

    @Test
    void incrementDispatchRetryCountDoesNotTouchAJobThatLeftPending() {
        final long jobId = insertJob("RUNNING");

        assertThat(writer.incrementDispatchRetryCount(GradingJob.pending(jobId, UUID.randomUUID()),
                Duration.ofSeconds(30))).isFalse();

        assertThat(row(jobId)).containsEntry("dispatch_retry_count", 0).containsEntry("next_retry_at", null);
    }

    @Test
    void parkPendingParksTheJobWithoutIncrementingAttempts() {
        final long jobId = insertJob("PENDING");
        final Instant before = Instant.now();

        assertThat(writer.parkPending(GradingJob.pending(jobId, UUID.randomUUID()),
                Duration.ofSeconds(30))).isTrue();

        assertThat(row(jobId)).containsEntry("retry_count", 0).containsEntry("dispatch_retry_count", 0);
        assertThat(nextRetryAt(jobId)).isBetween(before.plusSeconds(20), before.plusSeconds(40));
    }

    @Test
    void parkPendingDoesNotTouchAJobThatLeftPending() {
        final long jobId = insertJob("RUNNING");

        assertThat(writer.parkPending(GradingJob.pending(jobId, UUID.randomUUID()),
                Duration.ofSeconds(30))).isFalse();

        assertThat(row(jobId)).containsEntry("retry_count", 0).containsEntry("dispatch_retry_count", 0);
        assertThat(nextRetryAt(jobId)).isNull();
    }

    @Test
    void aPendingJobIsDispatchedEndToEndWithExactlyOneDispatch() {
        final long jobId = insertJob("PENDING");
        final byte[] tests = TestTarballs.tarGz(Map.of("root/ej1/grading.yml", """
                schemaVersion: 1
                profile: java21-junit
                image: runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa
                suites:
                  - id: basicos
                    name: "Basicos"
                    points: 100
                    select: { classes: ["ej4.BasicTest"] }
                    scoring: proportional
                """));
        final FakeGradingPipeline pipeline = new FakeGradingPipeline();
        final PendingJobStep step = new PendingJobStep(new TarballDownloader(ref -> tests),
                GradingProfileFixtures.parser(), new PipelineRouter(List.of(pipeline), pipelineTargets),
                targetResolver, new JobOutcomePorts(writer, () -> { }),
                new JobRetryPolicies(new RetryPolicy(new RetryConfig(3, Duration.ofSeconds(1), Duration.ofSeconds(30), 2)), new RetryPolicy(new RetryConfig(3, Duration.ofSeconds(1), Duration.ofSeconds(30), 2))),
                Clock.systemUTC());

        new TransactionTemplate(transactionManager).executeWithoutResult(
                status -> pendingJobs.fetchPending(10).forEach(step::process));

        assertThat(pipeline.runsLaunched()).isEqualTo(1);
        assertThat(row(jobId)).containsEntry("state", "DISPATCHED").containsEntry("workflow_run_id", "fake-run-1");
        assertThat(row(jobId).get("grading_config").toString()).contains("java21-junit");
    }

    @Test
    void aPersistentlyRetryableDownloadEndsInfraFailedAfterTheMaxAttempts() {
        final long jobId = insertJob("PENDING");
        final PendingJobStep step = new PendingJobStep(new TarballDownloader(ref -> {
            throw new TransientDownloadException("rate limited");
        }), GradingProfileFixtures.parser(),
                new PipelineRouter(List.of(new FakeGradingPipeline()), pipelineTargets), targetResolver, new JobOutcomePorts(writer, () -> { }),
                new JobRetryPolicies(new RetryPolicy(new RetryConfig(3, Duration.ofSeconds(1), Duration.ofSeconds(30), 2)), new RetryPolicy(new RetryConfig(3, Duration.ofSeconds(1), Duration.ofSeconds(30), 2))),
                Clock.systemUTC());

        for (int cycle = 0; cycle < 4; cycle++) {
            new TransactionTemplate(transactionManager).executeWithoutResult(
                    status -> pendingJobs.fetchPending(10).forEach(step::process));
            // A cycle that runs before the wait is over leaves the parked job alone.
            new TransactionTemplate(transactionManager).executeWithoutResult(
                    status -> pendingJobs.fetchPending(10).forEach(step::process));
            waitIsOver(jobId);
        }

        assertThat(row(jobId)).containsEntry("state", "INFRA_FAILED").containsEntry("retry_count", 3);
    }

    private UUID executionIdOf(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT execution_id FROM grading_job WHERE job_id = ?", UUID.class, jobId);
    }

    private void insertExecution(final UUID executionId, final String status) {
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, status) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', 'student-1', 'course-1', ?, ?)",
                executionId, "key-" + executionId, status);
    }

    private String executionStatus(final UUID executionId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM executions WHERE id = ?", String.class, executionId);
    }

    private Instant nextRetryAt(final long jobId) {
        final java.sql.Timestamp ts = jdbcTemplate.queryForObject(
                "SELECT next_retry_at FROM grading_job WHERE job_id = ?", java.sql.Timestamp.class, jobId);
        return ts != null ? ts.toInstant() : null;
    }

    // Moves the wait of a parked job into the past, as if the clock had passed it.
    private void waitIsOver(final long jobId) {
        jdbcTemplate.update("UPDATE grading_job SET next_retry_at = CURRENT_TIMESTAMP - INTERVAL '1 second' "
                + "WHERE job_id = ? AND next_retry_at IS NOT NULL", jobId);
    }

    @Test
    void redispatchMovesADispatchedJobBackToPendingOnceAndCountsIt() {
        final long jobId = insertJob("DISPATCHED");
        jdbcTemplate.update("UPDATE grading_job SET workflow_run_id = 'run-1', dispatched_at = now(), "
                + "dispatch_retry_count = 2 WHERE job_id = ?", jobId);
        final GradingJob job = GradingJob.dispatched(jobId, UUID.randomUUID(), WHEN);
        job.markRedispatched();

        final boolean won = writer.markRedispatchedFromDispatched(job);

        assertThat(won).isTrue();
        final Map<String, Object> row = row(jobId);
        assertThat(row).containsEntry("state", "PENDING")
                .containsEntry("redispatch_count", 1)
                .containsEntry("dispatch_retry_count", 0)
                .containsEntry("workflow_run_id", null)
                .containsEntry("dispatched_at", null);
    }

    @Test
    void redispatchFromDispatchedLosesWhenTheJobAlreadySwitchedOnce() {
        final long jobId = insertJob("DISPATCHED");
        final GradingJob first = GradingJob.dispatched(jobId, UUID.randomUUID(), WHEN);
        first.markRedispatched();
        assertThat(writer.markRedispatchedFromDispatched(first)).isTrue();
        jdbcTemplate.update("UPDATE grading_job SET state = 'DISPATCHED' WHERE job_id = ?", jobId);
        final GradingJob second = GradingJob.dispatched(jobId, UUID.randomUUID(), WHEN);
        second.markRedispatched();

        assertThat(writer.markRedispatchedFromDispatched(second)).isFalse();

        assertThat(row(jobId)).containsEntry("state", "DISPATCHED").containsEntry("redispatch_count", 1);
    }

    @Test
    void redispatchFromDispatchedLosesWhenTheJobAlreadyMovedOn() {
        final long jobId = insertJob("RUNNING");
        final GradingJob job = GradingJob.dispatched(jobId, UUID.randomUUID(), WHEN);
        job.markRedispatched();

        assertThat(writer.markRedispatchedFromDispatched(job)).isFalse();

        assertThat(row(jobId)).containsEntry("state", "RUNNING").containsEntry("redispatch_count", 0);
    }

    @Test
    void redispatchFromPendingCountsOnceAndResetsTheDispatchAttempts() {
        final long jobId = insertJob("PENDING");
        jdbcTemplate.update("UPDATE grading_job SET dispatch_retry_count = 3, "
                + "next_retry_at = now() + interval '1 hour' WHERE job_id = ?", jobId);
        final GradingJob job = GradingJob.pending(jobId, UUID.randomUUID());
        job.markRedispatched();

        assertThat(writer.markRedispatchedFromPending(job)).isTrue();

        assertThat(row(jobId)).containsEntry("state", "PENDING")
                .containsEntry("redispatch_count", 1)
                .containsEntry("dispatch_retry_count", 0)
                .containsEntry("next_retry_at", null);
        assertThat(writer.markRedispatchedFromPending(job)).isFalse();
        assertThat(row(jobId)).containsEntry("redispatch_count", 1);
    }

    @Test
    void redispatchFromPendingLosesWhenTheJobIsNotPending() {
        final long jobId = insertJob("DISPATCHED");
        final GradingJob job = GradingJob.pending(jobId, UUID.randomUUID());
        job.markRedispatched();

        assertThat(writer.markRedispatchedFromPending(job)).isFalse();

        assertThat(row(jobId)).containsEntry("state", "DISPATCHED").containsEntry("redispatch_count", 0);
    }

    @Test
    void aRedispatchedPendingJobIsClaimedWithItsRedispatchCount() {
        final long jobId = insertJob("PENDING");
        final GradingJob job = GradingJob.pending(jobId, UUID.randomUUID());
        job.markRedispatched();
        writer.markRedispatchedFromPending(job);

        final List<GradingJob> claimed = new TransactionTemplate(transactionManager)
                .execute(status -> pendingJobs.fetchPending(10));

        assertThat(claimed).singleElement().satisfies(j -> assertThat(j.getRedispatchCount()).isEqualTo(1));
    }

    // HU-5.6-T8: the single switch is shared by both paths, so whichever UPDATE wins first closes the other.
    @Test
    void afterTheDispatchedSwitchThePendingSwitchCanNeverWinToo() {
        final long jobId = insertJob("DISPATCHED");
        final GradingJob job = GradingJob.dispatched(jobId, UUID.randomUUID(), WHEN);
        job.markRedispatched();
        assertThat(writer.markRedispatchedFromDispatched(job)).isTrue();

        assertThat(writer.markRedispatchedFromPending(job)).isFalse();

        assertThat(row(jobId)).containsEntry("state", "PENDING").containsEntry("redispatch_count", 1);
    }

    @Test
    void afterThePendingSwitchTheDispatchedSwitchCanNeverWinToo() {
        final long jobId = insertJob("PENDING");
        final GradingJob job = GradingJob.pending(jobId, UUID.randomUUID());
        job.markRedispatched();
        assertThat(writer.markRedispatchedFromPending(job)).isTrue();
        jdbcTemplate.update("UPDATE grading_job SET state = 'DISPATCHED' WHERE job_id = ?", jobId);

        assertThat(writer.markRedispatchedFromDispatched(job)).isFalse();

        assertThat(row(jobId)).containsEntry("state", "DISPATCHED").containsEntry("redispatch_count", 1);
    }

    @Test
    void aSwitchedJobStillFailsOnTheSecondCiInsteadOfSwitchingAgain() {
        final long jobId = insertJob("DISPATCHED");
        final GradingJob job = GradingJob.dispatched(jobId, UUID.randomUUID(), WHEN);
        job.markRedispatched();
        writer.markRedispatchedFromDispatched(job);
        jdbcTemplate.update("UPDATE grading_job SET state = 'DISPATCHED' WHERE job_id = ?", jobId);

        assertThat(writer.markInfraFailedFromDispatched(infraFailedFromDispatched(jobId))).isTrue();

        assertThat(row(jobId)).containsEntry("state", "INFRA_FAILED").containsEntry("redispatch_count", 1);
    }

    @Test
    void markRetriedFromRunningMovesRunningJobBackToPendingOnceAndKeepsExecutionOpen() {
        final long jobId = insertJob("RUNNING");
        final UUID executionId = executionIdOf(jobId);
        insertExecution(executionId, "RUNNING");
        jdbcTemplate.update("UPDATE grading_job SET claimed_run_id = 'run-1', claimed_run_attempt = 1, "
                + "claimed_at = now(), workflow_run_id = 'wf-1', dispatched_at = now(), "
                + "retry_count = 1, dispatch_retry_count = 2 WHERE job_id = ?", jobId);
        final GradingJob job = GradingJob.running(jobId, executionId, WHEN);
        job.markRetriedFromRunning();

        final boolean won = writer.markRetriedFromRunning(job);

        assertThat(won).isTrue();
        final Map<String, Object> row = row(jobId);
        assertThat(row).containsEntry("state", "PENDING")
                .containsEntry("infra_retry_count", 1)
                .containsEntry("retry_count", 0)
                .containsEntry("dispatch_retry_count", 0)
                .containsEntry("next_retry_at", null)
                .containsEntry("claimed_run_id", null)
                .containsEntry("claimed_run_attempt", null)
                .containsEntry("claimed_at", null)
                .containsEntry("workflow_run_id", null)
                .containsEntry("dispatched_at", null);
        assertThat(executionStatus(executionId)).isEqualTo("RUNNING");
        final Integer outboxCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox_messages", Integer.class);
        assertThat(outboxCount).isZero();
    }

    @Test
    void markRetriedFromRunningLosesWhenAlreadyRetriedOnce() {
        final long retriedJobId = insertJob("RUNNING");
        jdbcTemplate.update("UPDATE grading_job SET infra_retry_count = 1 WHERE job_id = ?", retriedJobId);
        final GradingJob alreadyRetried = GradingJob.running(retriedJobId, UUID.randomUUID(), WHEN);
        alreadyRetried.markRetriedFromRunning();

        assertThat(writer.markRetriedFromRunning(alreadyRetried)).isFalse();
        assertThat(row(retriedJobId)).containsEntry("state", "RUNNING").containsEntry("infra_retry_count", 1);
    }

    @Test
    void markRetriedFromRunningLosesWhenJobAlreadyLeftRunning() {
        final long completedJobId = insertJob("COMPLETED");
        final GradingJob completed = GradingJob.running(completedJobId, UUID.randomUUID(), WHEN);
        completed.markRetriedFromRunning();

        assertThat(writer.markRetriedFromRunning(completed)).isFalse();
        assertThat(row(completedJobId)).containsEntry("state", "COMPLETED").containsEntry("infra_retry_count", 0);
    }

    private Map<String, Object> row(final long jobId) {
        return jdbcTemplate.queryForMap("SELECT * FROM grading_job WHERE job_id = ?", jobId);
    }

    private long insertJob(final String state) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, 'attempt-1', 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', ?, 1)",
                executionId, SHA, SHA, state);
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?::uuid", Long.class, executionId);
    }
}
