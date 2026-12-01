package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.RunningGradingJobs;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU-2.4-T2 against real PostgreSQL: the read adapter returns stale RUNNING
 * rows of {@code grading_job} based on configured or fallback timeouts plus margin.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RunningGradingJobsAdapterIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final Instant NOW = Instant.parse("2026-10-09T12:00:00Z");
    private static final int MARGIN_SECONDS = 30;

    @Autowired
    private RunningGradingJobs runningJobs;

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
        jdbcTemplate.update("UPDATE grading_profile SET default_timeout_sec = 120, max_timeout_sec = 120 WHERE id = 'java21-junit'");
    }

    @Test
    void returnsOnlyRunningJobsExceedingConfiguredTimeoutPlusMargin() {
        // timeoutSec = 60, margin = 30 -> total = 90s.
        // Stale if claimed_at < NOW - 90s.
        final String config = "{\"limits\":{\"timeoutSec\":60}}";
        final long staleJob = insertJob("RUNNING", NOW.minusSeconds(95), config);
        insertJob("RUNNING", NOW.minusSeconds(85), config);
        insertJob("PENDING", NOW.minusSeconds(95), config);
        insertJob("DISPATCHED", NOW.minusSeconds(95), config);
        insertJob("COMPLETED", NOW.minusSeconds(95), config);

        final List<GradingJob> result = runningJobs.fetchStaleRunning(NOW, MARGIN_SECONDS);

        assertThat(result).extracting(GradingJob::getJobId).containsExactly(staleJob);
        assertThat(result.get(0).getState()).isEqualTo(GradingJobState.RUNNING);
    }

    @Test
    void appliesFallbackTimeoutOf120SecondsWhenConfigLacksTimeout() {
        // Fallback from profile default_timeout_sec = 120s, margin = 30 -> total = 150s.
        final String emptyConfig = "{}";
        final long staleJob = insertJob("RUNNING", NOW.minusSeconds(155), emptyConfig);
        insertJob("RUNNING", NOW.minusSeconds(145), emptyConfig);

        final List<GradingJob> result = runningJobs.fetchStaleRunning(NOW, MARGIN_SECONDS);

        assertThat(result).extracting(GradingJob::getJobId).containsExactly(staleJob);
    }

    @Test
    void respectsUpdatedProfileDefaultTimeoutWhenConfigLacksTimeout() {
        jdbcTemplate.update("UPDATE grading_profile SET default_timeout_sec = 60, max_timeout_sec = 60 WHERE id = 'java21-junit'");
        // Fallback from profile default_timeout_sec = 60s, margin = 30 -> total = 90s.
        final String emptyConfig = "{}";
        final long staleJob = insertJob("RUNNING", NOW.minusSeconds(95), emptyConfig);
        insertJob("RUNNING", NOW.minusSeconds(85), emptyConfig);

        final List<GradingJob> result = runningJobs.fetchStaleRunning(NOW, MARGIN_SECONDS);

        assertThat(result).extracting(GradingJob::getJobId).containsExactly(staleJob);
    }

    @Test
    void appliesFallbackTimeoutWhenGradingConfigIsNull() {
        // Fallback = 120s, margin = 30 -> total = 150s.
        final long staleJob = insertJob("RUNNING", NOW.minusSeconds(160), null);
        insertJob("RUNNING", NOW.minusSeconds(140), null);

        final List<GradingJob> result = runningJobs.fetchStaleRunning(NOW, MARGIN_SECONDS);

        assertThat(result).extracting(GradingJob::getJobId).containsExactly(staleJob);
    }

    @Test
    void appliesFallbackTimeoutWhenProfileRowIsMissingAndConfigLacksTimeout() {
        // Missing profile row ('unknown-profile' not in grading_profile) and no timeout in config.
        // Fallback = 120s, margin = 30 -> total = 150s.
        final String emptyConfig = "{}";
        final long staleJob = insertJobWithProfile("RUNNING", NOW.minusSeconds(160), emptyConfig, "unknown-profile");
        insertJobWithProfile("RUNNING", NOW.minusSeconds(140), emptyConfig, "unknown-profile");

        final List<GradingJob> result = runningJobs.fetchStaleRunning(NOW, MARGIN_SECONDS);

        assertThat(result).extracting(GradingJob::getJobId).containsExactly(staleJob);
    }

    @Test
    void parsesTopLevelTimeoutSecWhenLimitsObjectIsMissing() {
        // top-level timeoutSec = 40, margin = 30 -> total = 70s.
        final String topLevelConfig = "{\"timeoutSec\":40}";
        final long staleJob = insertJob("RUNNING", NOW.minusSeconds(75), topLevelConfig);
        insertJob("RUNNING", NOW.minusSeconds(65), topLevelConfig);

        final List<GradingJob> result = runningJobs.fetchStaleRunning(NOW, MARGIN_SECONDS);

        assertThat(result).extracting(GradingJob::getJobId).containsExactly(staleJob);
    }

    @Test
    void aNonNumericTimeoutFallsBackInsteadOfBreakingTheWholeSweep() {
        // A malformed timeoutSec must fall to the next fallback (profile default 120s + 30s margin = 150s)
        // and must not make the query fail for the healthy rows.
        final long healthyStale = insertJob("RUNNING", NOW.minusSeconds(95), "{\"limits\":{\"timeoutSec\":60}}");
        final long poisonedStale = insertJob("RUNNING", NOW.minusSeconds(160), "{\"limits\":{\"timeoutSec\":\"abc\"}}");
        insertJob("RUNNING", NOW.minusSeconds(140), "{\"timeoutSec\":\"12.5\"}");

        final List<GradingJob> result = runningJobs.fetchStaleRunning(NOW, MARGIN_SECONDS);

        assertThat(result).extracting(GradingJob::getJobId).containsExactly(healthyStale, poisonedStale);
    }

    @Test
    void ignoresRunningJobsWithNullClaimedAt() {
        insertJob("RUNNING", null, "{\"limits\":{\"timeoutSec\":60}}");

        final List<GradingJob> result = runningJobs.fetchStaleRunning(NOW, MARGIN_SECONDS);

        assertThat(result).isEmpty();
    }

    @Test
    void mapsJobIdExecutionIdAndClaimedAtProperly() {
        final UUID executionId = UUID.randomUUID();
        final Instant claimedAt = NOW.minusSeconds(200);
        final long jobId = insertJob("RUNNING", claimedAt, "{\"limits\":{\"timeoutSec\":60}}", executionId);

        final List<GradingJob> result = runningJobs.fetchStaleRunning(NOW, MARGIN_SECONDS);

        assertThat(result).hasSize(1);
        final GradingJob job = result.get(0);
        assertThat(job.getJobId()).isEqualTo(jobId);
        assertThat(job.getExecutionId()).isEqualTo(executionId);
        assertThat(job.getClaimedAt()).isEqualTo(claimedAt);
        assertThat(job.getState()).isEqualTo(GradingJobState.RUNNING);
    }

    @Test
    void returnsJobsOrderedByJobIdAscending() {
        final String config = "{\"limits\":{\"timeoutSec\":60}}";
        final long first = insertJob("RUNNING", NOW.minusSeconds(120), config);
        final long second = insertJob("RUNNING", NOW.minusSeconds(110), config);
        final long third = insertJob("RUNNING", NOW.minusSeconds(100), config);

        final List<GradingJob> result = runningJobs.fetchStaleRunning(NOW, MARGIN_SECONDS);

        assertThat(result).extracting(GradingJob::getJobId).containsExactly(first, second, third);
    }

    @Test
    void respectsTheBatchSize() {
        final String config = "{\"limits\":{\"timeoutSec\":60}}";
        final long first = insertJob("RUNNING", NOW.minusSeconds(120), config);
        final long second = insertJob("RUNNING", NOW.minusSeconds(110), config);
        insertJob("RUNNING", NOW.minusSeconds(100), config);

        final List<GradingJob> result = runningJobs.fetchStaleRunning(NOW, MARGIN_SECONDS, 2);

        assertThat(result).extracting(GradingJob::getJobId).containsExactly(first, second);
    }

    @Test
    void mapsInfraRetryCountOntoReturnedGradingJob() {
        final String config = "{\"limits\":{\"timeoutSec\":60}}";
        final long firstTimeout = insertJob("RUNNING", NOW.minusSeconds(120), config);
        final long secondTimeout = insertJob("RUNNING", NOW.minusSeconds(110), config);
        jdbcTemplate.update("UPDATE grading_job SET infra_retry_count = 1 WHERE job_id = ?", secondTimeout);

        final List<GradingJob> result = runningJobs.fetchStaleRunning(NOW, MARGIN_SECONDS);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).getJobId()).isEqualTo(firstTimeout);
        assertThat(result.get(0).getInfraRetryCount()).isZero();
        assertThat(result.get(1).getJobId()).isEqualTo(secondTimeout);
        assertThat(result.get(1).getInfraRetryCount()).isEqualTo(1);
    }

    @Test
    void aRunBudgetLargerThanTheConfiguredTimeoutKeepsTheJobFreshUntilBudgetPlusMargin() {
        // Configured timeoutSec = 60, but run_budget_sec = 300 (a per-component job), margin = 30 -> total = 330s.
        final String config = "{\"limits\":{\"timeoutSec\":60}}";
        final long freshJob = insertJob("RUNNING", NOW.minusSeconds(325), config);
        final long staleJob = insertJob("RUNNING", NOW.minusSeconds(335), config);
        setRunBudget(freshJob, 300);
        setRunBudget(staleJob, 300);

        final List<GradingJob> result = runningJobs.fetchStaleRunning(NOW, MARGIN_SECONDS);

        assertThat(result).extracting(GradingJob::getJobId).containsExactly(staleJob);
    }

    @Test
    void aRunBudgetReplacesTheConfiguredTimeoutEvenWhenItIsSmaller() {
        // run_budget_sec = 40, configured timeoutSec = 600, margin = 30 -> total = 70s, not 630s.
        final long staleJob = insertJob("RUNNING", NOW.minusSeconds(75), "{\"limits\":{\"timeoutSec\":600}}");
        setRunBudget(staleJob, 40);

        final List<GradingJob> result = runningJobs.fetchStaleRunning(NOW, MARGIN_SECONDS);

        assertThat(result).extracting(GradingJob::getJobId).containsExactly(staleJob);
    }

    @Test
    void aNullRunBudgetKeepsTheConfiguredTimeoutNextToAJobWithABudget() {
        // The job without a budget keeps timeoutSec = 60 + 30 = 90s while the other one waits for its 330s.
        final String config = "{\"limits\":{\"timeoutSec\":60}}";
        final long withoutBudget = insertJob("RUNNING", NOW.minusSeconds(95), config);
        final long withBudget = insertJob("RUNNING", NOW.minusSeconds(95), config);
        setRunBudget(withBudget, 300);

        final List<GradingJob> result = runningJobs.fetchStaleRunning(NOW, MARGIN_SECONDS);

        assertThat(result).extracting(GradingJob::getJobId).containsExactly(withoutBudget);
    }

    private void setRunBudget(final long jobId, final int runBudgetSec) {
        jdbcTemplate.update("UPDATE grading_job SET run_budget_sec = ? WHERE job_id = ?", runBudgetSec, jobId);
    }

    private long insertJob(final String state, final Instant claimedAt, final String config) {
        return insertJob(state, claimedAt, config, UUID.randomUUID());
    }

    private long insertJob(final String state, final Instant claimedAt, final String config, final UUID executionId) {
        return insertJobWithProfile(state, claimedAt, config, "java21-junit", executionId);
    }

    private long insertJobWithProfile(final String state, final Instant claimedAt, final String config, final String profileId) {
        return insertJobWithProfile(state, claimedAt, config, profileId, UUID.randomUUID());
    }

    private long insertJobWithProfile(final String state, final Instant claimedAt, final String config,
                                      final String profileId, final UUID executionId) {
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, claimed_at, "
                        + "grading_config, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "?, ?, ?, CAST(? AS jsonb), 1)",
                executionId, UUID.randomUUID().toString(), SHA, SHA, profileId, state,
                claimedAt != null ? Timestamp.from(claimedAt) : null, config);
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?::uuid",
                Long.class, executionId);
    }
}
