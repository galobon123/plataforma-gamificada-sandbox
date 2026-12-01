package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.domain.DispatchRecord;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.JobAlreadyClaimedException;
import ar.edu.utn.frc.tup.p4.grading.domain.JobClaim;
import ar.edu.utn.frc.tup.p4.grading.domain.JobNotReadyException;
import ar.edu.utn.frc.tup.p4.grading.domain.JobNotServableException;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestUnavailableException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobClaims;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.grading.usecase.ClaimGradingJob;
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
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * HU-3.1-T2 against real PostgreSQL: the guarded claim UPDATE (one winner, no
 * write on a job that is not DISPATCHED) and the narrow re-read.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GradingJobClaimIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    private static final String VALID_CONFIG = "{\"schemaVersion\":1,\"profile\":\"java21-junit\","
            + "\"image\":\"ghcr.io/x/y@sha256:" + "b".repeat(64) + "\","
            + "\"suites\":[{\"id\":\"basicos\",\"name\":\"Basicos\",\"points\":100,"
            + "\"select\":{\"classes\":[\"ej4.BasicTest\"]},\"scoring\":\"proportional\"}]}";

    @Autowired
    private GradingJobClaims claims;

    @Autowired
    private ClaimGradingJob claimGradingJob;

    @Autowired
    private GradingJobWriter writer;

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
    void claimingADispatchedJobMovesItToRunningAndRecordsTheRun() {
        final long jobId = insertJob("DISPATCHED", null, "run-1");
        final Instant at = Instant.parse("2026-01-02T03:04:05Z");

        assertThat(claims.claimDispatched(jobId, "run-1", 1, at, null)).isTrue();

        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
        assertThat(claimedRunId(jobId)).isEqualTo("run-1");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT claimed_run_attempt FROM grading_job WHERE job_id = ?",
                Integer.class, jobId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT claimed_at FROM grading_job WHERE job_id = ?",
                Timestamp.class, jobId).toInstant()).isEqualTo(at);
    }

    @Test
    void theClaimStoresTheRunBudgetAndANullBudgetStoresNull() {
        final long withBudget = insertJob("DISPATCHED", null, "run-1");
        final long withoutBudget = insertJob("DISPATCHED", null, "run-2");

        assertThat(claims.claimDispatched(withBudget, "run-1", 1, Instant.now(), 300)).isTrue();
        assertThat(claims.claimDispatched(withoutBudget, "run-2", 1, Instant.now(), null)).isTrue();

        assertThat(runBudgetOf(withBudget)).isEqualTo(300);
        assertThat(runBudgetOf(withoutBudget)).isNull();
    }

    @Test
    void aSecondClaimMatchesNothingAndLeavesTheRowUnchanged() {
        final long jobId = insertJob("DISPATCHED", null, null, "JENKINS");
        claims.claimDispatched(jobId, "jenkins:run-1", 1, Instant.parse("2026-01-02T03:04:05Z"), null);

        assertThat(claims.claimDispatched(jobId, "jenkins:run-2", 7, Instant.parse("2027-01-01T00:00:00Z"), null))
                .isFalse();

        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
        assertThat(claimedRunId(jobId)).isEqualTo("jenkins:run-1");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT claimed_run_attempt FROM grading_job WHERE job_id = ?",
                Integer.class, jobId)).isEqualTo(1);
    }

    @Test
    void aPendingJobIsNotClaimable() {
        final long jobId = insertJob("PENDING");

        assertThat(claims.claimDispatched(jobId, "run-1", 1, Instant.now(), null)).isFalse();

        assertThat(stateOf(jobId)).isEqualTo("PENDING");
        assertThat(claimedRunId(jobId)).isNull();
    }

    @Test
    void claimingADispatchedJobWithMatchingWorkflowRunIdSucceeds() {
        final long jobId = insertJob("DISPATCHED", null, "run-1");
        final Instant at = Instant.parse("2026-01-02T03:04:05Z");

        assertThat(claims.claimDispatched(jobId, "run-1", 1, at, null)).isTrue();

        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
        assertThat(claimedRunId(jobId)).isEqualTo("run-1");
    }

    @Test
    void claimingADispatchedJobWithDifferentWorkflowRunIdFails() {
        final long jobId = insertJob("DISPATCHED", null, "run-1");
        final Instant at = Instant.parse("2026-01-02T03:04:05Z");

        assertThat(claims.claimDispatched(jobId, "run-2", 1, at, null)).isFalse();

        assertThat(stateOf(jobId)).isEqualTo("DISPATCHED");
        assertThat(claimedRunId(jobId)).isNull();
    }

    @Test
    void useCaseThrowsAlreadyClaimedWhenDispatchedToDifferentWorkflowRun() {
        final long jobId = insertJob("DISPATCHED", VALID_CONFIG, "run-1");

        assertThatThrownBy(() -> claimGradingJob.claim(jobId, "run-2", 1))
                .isInstanceOf(JobAlreadyClaimedException.class);

        assertThat(stateOf(jobId)).isEqualTo("DISPATCHED");
        assertThat(claimedRunId(jobId)).isNull();
    }

    @Test
    void currentClaimReportsDispatchedWorkflowRunId() {
        final long jobId = insertJob("DISPATCHED", null, "run-1");

        assertThat(claims.currentClaim(jobId)).contains(new JobClaim("DISPATCHED", null, "run-1"));
    }

    @Test
    void currentClaimReportsTheStateAndTheClaimingRun() {
        final long jobId = insertJob("DISPATCHED", null, "run-1");
        claims.claimDispatched(jobId, "run-1", 1, Instant.now(), null);

        assertThat(claims.currentClaim(jobId)).contains(new JobClaim("RUNNING", "run-1", "run-1"));
    }

    @Test
    void currentClaimOfAnUnclaimedJobHasNoRun() {
        final long jobId = insertJob("DISPATCHED");

        assertThat(claims.currentClaim(jobId)).contains(new JobClaim("DISPATCHED", null));
    }

    @Test
    void currentClaimOfAMissingJobIsEmpty() {
        assertThat(claims.currentClaim(999_999L)).isEmpty();
    }

    @Test
    void exactlyOneOfTwoSimultaneousClaimsWins() throws Exception {
        final long jobId = insertJob("DISPATCHED", null, null, "JENKINS");
        final CyclicBarrier startLine = new CyclicBarrier(2);
        final ExecutorService pool = Executors.newFixedThreadPool(2);

        try {
            final Future<Boolean> first = pool.submit(() -> claimFrom(startLine, jobId, "jenkins:run-1"));
            final Future<Boolean> second = pool.submit(() -> claimFrom(startLine, jobId, "jenkins:run-2"));

            int winners = 0;
            for (Future<Boolean> attempt : List.of(first, second)) {
                if (attempt.get(30, TimeUnit.SECONDS)) {
                    winners++;
                }
            }

            assertThat(winners).isEqualTo(1);
            assertThat(stateOf(jobId)).isEqualTo("RUNNING");
            assertThat(claimedRunId(jobId)).isIn("jenkins:run-1", "jenkins:run-2");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theUseCaseLetsExactlyOneOfTwoRunsWinAndRejectsTheOther() throws Exception {
        final long jobId = insertJob("DISPATCHED", VALID_CONFIG, null, "JENKINS");
        final CyclicBarrier startLine = new CyclicBarrier(2);
        final ExecutorService pool = Executors.newFixedThreadPool(2);

        try {
            final Future<Object> first = pool.submit(() -> useCaseFrom(startLine, jobId, "jenkins:run-1"));
            final Future<Object> second = pool.submit(() -> useCaseFrom(startLine, jobId, "jenkins:run-2"));
            final List<Object> outcomes = List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));

            assertThat(outcomes).filteredOn(GradingManifest.class::isInstance).hasSize(1);
            assertThat(outcomes).filteredOn(JobAlreadyClaimedException.class::isInstance).hasSize(1);
            assertThat(stateOf(jobId)).isEqualTo("RUNNING");
            final Object winner = outcomes.stream().filter(GradingManifest.class::isInstance).findFirst().orElseThrow();
            assertThat(((GradingManifest) winner).jobId()).isEqualTo(Long.toString(jobId));
            assertThat(claimedRunId(jobId)).isIn("jenkins:run-1", "jenkins:run-2");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theSameRunOnAnotherAttemptGetsTheSameManifestAndTheRowStaysUntouched() {
        final long jobId = insertJob("DISPATCHED", VALID_CONFIG, "run-1");
        final GradingManifest firstManifest = claimGradingJob.claim(jobId, "run-1", 1);
        final Timestamp claimedAt = jdbcTemplate.queryForObject(
                "SELECT claimed_at FROM grading_job WHERE job_id = ?", Timestamp.class, jobId);

        final GradingManifest again = claimGradingJob.claim(jobId, "run-1", 2);

        assertThat(again).isEqualTo(firstManifest);
        assertThat(claimedRunId(jobId)).isEqualTo("run-1");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT claimed_run_attempt FROM grading_job WHERE job_id = ?",
                Integer.class, jobId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT claimed_at FROM grading_job WHERE job_id = ?", Timestamp.class, jobId)).isEqualTo(claimedAt);
    }

    @Test
    void anUnavailableManifestLeavesTheJobDispatchedAndUnclaimed() {
        final long jobId = insertJob("DISPATCHED", null, "run-1");

        assertThatThrownBy(() -> claimGradingJob.claim(jobId, "run-1", 1))
                .isInstanceOf(ManifestUnavailableException.class);

        assertThat(stateOf(jobId)).isEqualTo("DISPATCHED");
        assertThat(claimedRunId(jobId)).isNull();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT claimed_at FROM grading_job WHERE job_id = ?", Timestamp.class, jobId)).isNull();
    }

    @Test
    void pendingJobIsNotReadyAndRowUntouched() {
        final long jobId = insertJob("PENDING", VALID_CONFIG);

        assertThatThrownBy(() -> claimGradingJob.claim(jobId, "run-1", 1))
                .isInstanceOf(JobNotReadyException.class);

        assertThat(stateOf(jobId)).isEqualTo("PENDING");
        assertThat(claimedRunId(jobId)).isNull();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT claimed_at FROM grading_job WHERE job_id = ?", Timestamp.class, jobId)).isNull();
    }

    @Test
    void completedJobClaimedBySameRunIsNotServable() {
        final long jobId = insertJob("DISPATCHED", VALID_CONFIG, "run-1");
        claimGradingJob.claim(jobId, "run-1", 1);
        jdbcTemplate.update("UPDATE grading_job SET state = 'COMPLETED' WHERE job_id = ?", jobId);

        assertThatThrownBy(() -> claimGradingJob.claim(jobId, "run-1", 2))
                .isInstanceOf(JobNotServableException.class);

        assertThat(stateOf(jobId)).isEqualTo("COMPLETED");
        assertThat(claimedRunId(jobId)).isEqualTo("run-1");
    }

    // Issue #567: a GitHub Actions job whose dispatch recorded no run id must not be claimable by any run,
    // otherwise any authenticated run could claim it and then read its tarballs.
    @Test
    void aGitHubJobWithoutARecordedRunIdIsNotClaimedByAnArbitraryRun() {
        final long jobId = insertJob("DISPATCHED", null, null, "GITHUB_ACTIONS");

        assertThat(claims.claimDispatched(jobId, "123456", 1, Instant.now(), null)).isFalse();

        assertThat(stateOf(jobId)).isEqualTo("DISPATCHED");
        assertThat(claimedRunId(jobId)).isNull();
    }

    @Test
    void aJenkinsJobWithoutARecordedRunIdIsClaimedByAJenkinsRun() {
        final long jobId = insertJob("DISPATCHED", null, null, "JENKINS");

        assertThat(claims.claimDispatched(jobId, "jenkins:grade#7", 1, Instant.now(), null)).isTrue();

        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
        assertThat(claimedRunId(jobId)).isEqualTo("jenkins:grade#7");
    }

    @Test
    void aJenkinsJobWithoutARecordedRunIdIsNotClaimedByANonJenkinsRun() {
        final long jobId = insertJob("DISPATCHED", null, null, "JENKINS");

        assertThat(claims.claimDispatched(jobId, "123456", 1, Instant.now(), null)).isFalse();

        assertThat(stateOf(jobId)).isEqualTo("DISPATCHED");
        assertThat(claimedRunId(jobId)).isNull();
    }

    // HU-5.6-T8: after the one switch, workflow_run_id is cleared and the new CI may give no run id yet.
    // A late claim from the original run (other CI kind) must not win in that window.
    @Test
    void aLateJenkinsRunCannotClaimAJobSwitchedToActionsBeforeItHasARunId() {
        final long jobId = insertJob("DISPATCHED", null, "jenkins:grade#3");
        jdbcTemplate.update("UPDATE grading_job SET executor_kind = 'JENKINS' WHERE job_id = ?", jobId);
        switchTo(jobId, 1L);

        assertThat(claims.claimDispatched(jobId, "jenkins:grade#3", 1, Instant.now(), null)).isFalse();
        assertThat(stateOf(jobId)).isEqualTo("DISPATCHED");

        assertThat(claims.claimDispatched(jobId, "987654", 1, Instant.now(), null)).isFalse();
        assertThat(stateOf(jobId)).isEqualTo("DISPATCHED");

        jdbcTemplate.update("UPDATE grading_job SET workflow_run_id = '987654' WHERE job_id = ?", jobId);
        assertThat(claims.claimDispatched(jobId, "987654", 1, Instant.now(), null)).isTrue();
        assertThat(claimedRunId(jobId)).isEqualTo("987654");
    }

    @Test
    void aLateActionsRunCannotClaimAJobSwitchedToJenkinsBeforeItHasARunId() {
        final long jobId = insertJob("DISPATCHED", null, "555");
        jdbcTemplate.update("UPDATE grading_job SET executor_kind = 'GITHUB_ACTIONS' WHERE job_id = ?", jobId);
        jdbcTemplate.update("INSERT INTO pipeline_target (name, kind, repo, workflow, ref, base_url, "
                + "credential_ref, active, is_default) VALUES ('Jenkins (t8)', 'JENKINS', 'jenkins/grade', "
                + "'grade', 'main', 'http://jenkins.invalid', 'env:JENKINS_TOKEN', TRUE, FALSE)");
        final Long jenkinsId = jdbcTemplate.queryForObject(
                "SELECT id FROM pipeline_target WHERE name = 'Jenkins (t8)'", Long.class);
        switchTo(jobId, jenkinsId);

        assertThat(claims.claimDispatched(jobId, "555", 1, Instant.now(), null)).isFalse();
        assertThat(stateOf(jobId)).isEqualTo("DISPATCHED");

        assertThat(claims.claimDispatched(jobId, "jenkins:grade#4", 1, Instant.now(), null)).isTrue();
        assertThat(claimedRunId(jobId)).isEqualTo("jenkins:grade#4");
    }

    // The job went DISPATCHED -> PENDING (switch) -> DISPATCHED on the target, with no receipt id.
    private void switchTo(final long jobId, final long targetId) {
        final GradingJob job = GradingJob.dispatched(jobId, UUID.randomUUID(), Instant.now());
        job.markRedispatched();
        assertThat(writer.markRedispatchedFromDispatched(job)).isTrue();
        final GradingJob next = GradingJob.pending(jobId, UUID.randomUUID());
        next.markDispatched(Instant.now());
        assertThat(writer.markDispatched(next,
                new DispatchRecord(new byte[] {1}, new byte[] {2}, "{\"profile\":\"java21-junit\"}", targetId, null)))
                .isTrue();
    }

    private Object useCaseFrom(final CyclicBarrier startLine, final long jobId, final String runId) {
        try {
            startLine.await(10, TimeUnit.SECONDS);
        } catch (Exception ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
        try {
            return claimGradingJob.claim(jobId, runId, 1);
        } catch (JobAlreadyClaimedException ex) {
            return ex;
        }
    }

    private boolean claimFrom(final CyclicBarrier startLine, final long jobId, final String runId) {
        try {
            startLine.await(10, TimeUnit.SECONDS);
        } catch (Exception ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
        return claims.claimDispatched(jobId, runId, 1, Instant.now(), null);
    }

    private long insertJob(final String state) {
        return insertJob(state, null, null);
    }

    private long insertJob(final String state, final String config) {
        return insertJob(state, config, null);
    }

    private long insertJob(final String state, final String config, final String workflowRunId) {
        return insertJob(state, config, workflowRunId, null);
    }

    private long insertJob(final String state, final String config, final String workflowRunId,
                           final String executorKind) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, grading_config, "
                        + "workflow_run_id, executor_kind, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', ?, CAST(? AS jsonb), ?, ?, 1)",
                executionId, "attempt-" + executionId, SHA, SHA, state, config, workflowRunId, executorKind);
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?::uuid",
                Long.class, executionId);
    }

    private Integer runBudgetOf(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT run_budget_sec FROM grading_job WHERE job_id = ?", Integer.class, jobId);
    }

    private String stateOf(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT state FROM grading_job WHERE job_id = ?", String.class, jobId);
    }

    private String claimedRunId(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT claimed_run_id FROM grading_job WHERE job_id = ?", String.class, jobId);
    }
}
