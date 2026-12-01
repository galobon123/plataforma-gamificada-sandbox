package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.executions.domain.port.GradingJobRegistry;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfileTestFixtures;
import ar.edu.utn.frc.tup.p4.grading.usecase.BuildGradingManifest;
import ar.edu.utn.frc.tup.p4.grading.usecase.ClaimGradingJob;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU-12.3-T2: the manifest of a job accepted through the real path is built from its frozen tool snapshot,
 * so a later catalog change reaches neither its first claim nor a retry, redispatch or regrade. A row
 * without snapshot (legacy) keeps reading the live catalog.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ManifestFromFrozenSnapshotIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String PROFILE = "java21-junit";

    private static final String NEW_IMAGE = "ghcr.io/test/runner@sha256:" + "e".repeat(64);

    private static final String SHA = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    private static final String NO_LIMITS = "{\"schemaVersion\":1,\"profile\":\"java21-junit\","
            + "\"suites\":[{\"id\":\"basicos\",\"name\":\"Basicos\",\"points\":100,"
            + "\"select\":{\"classes\":[\"ej4.BasicTest\"]},\"scoring\":\"proportional\"}]}";

    private static final String YML_LIMITS = "{\"schemaVersion\":1,\"profile\":\"java21-junit\","
            + "\"limits\":{\"timeoutSec\":60,\"memoryMb\":512},"
            + "\"suites\":[{\"id\":\"basicos\",\"name\":\"Basicos\",\"points\":100,"
            + "\"select\":{\"classes\":[\"ej4.BasicTest\"]},\"scoring\":\"proportional\"}]}";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private GradingJobRegistry jobRegistry;

    @Autowired
    private GradingJobRepository jobs;

    @Autowired
    private ClaimGradingJob claimGradingJob;

    @Autowired
    private BuildGradingManifest buildGradingManifest;

    @Autowired
    private GradingProfileWriter profileWriter;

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

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM execution_files");
        jdbcTemplate.update("DELETE FROM outbox_messages");
        jdbcTemplate.update("DELETE FROM grading_job");
        jdbcTemplate.update("DELETE FROM executions");
        profileWriter.save(GradingProfileTestFixtures.SEED);
    }

    private void changeCatalog() {
        jdbcTemplate.update("UPDATE grading_profile SET image = ?, tool_version = '9.9.9', cpus = 3.50,"
                        + " pids = 333, default_timeout_sec = 77, default_memory_mb = 999,"
                        + " max_timeout_sec = 900, max_memory_mb = 4096,"
                        + " timeout_options_sec = '[77, 900]'::jsonb, memory_options_mb = '[999, 4096]'::jsonb"
                        + " WHERE id = ?", NEW_IMAGE, PROFILE);
    }

    private UUID accept(final String config) {
        final UUID executionId = UUID.randomUUID();
        jobRegistry.insertPendingJob(executionId, UUID.randomUUID().toString(), PROFILE,
                new GradingInputs(new RepoRef("owner/app", SHA), new RepoRef("owner/tests", SHA), "ej1"),
                TestOrganizationIds.ORGANIZATION_ID);
        dispatch(executionId, config, "run-1");
        return executionId;
    }

    /** What the coordinator does to a PENDING job: dispatch it onto a workflow run. */
    private void dispatch(final UUID executionId, final String config, final String run) {
        final long jobId = jobIdOf(executionId);
        jdbcTemplate.update("UPDATE grading_job SET state = 'PENDING' WHERE job_id = ? AND state <> 'PENDING'", jobId);
        jobs.markDispatched(jobId, new byte[] {1}, new byte[] {1}, config, null, 1L, run, Instant.now());
    }

    private long jobIdOf(final UUID executionId) {
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?::uuid", Long.class, executionId);
    }

    private void assertOriginalCatalog(final GradingManifest m) {
        assertThat(m.runner().image()).isEqualTo(GradingProfileTestFixtures.SEED.image());
        assertThat(m.runner().limits().cpus()).isEqualByComparingTo(GradingProfileTestFixtures.SEED.cpus());
        assertThat(m.runner().limits().pids()).isEqualTo(GradingProfileTestFixtures.SEED.pids());
        assertThat(m.runner().limits().timeoutSec()).isEqualTo(GradingProfileTestFixtures.SEED.defaultTimeoutSec());
        assertThat(m.runner().limits().memoryMb()).isEqualTo(GradingProfileTestFixtures.SEED.defaultMemoryMb());
    }

    @Test
    void acceptThenCatalogLimitsChangeThenClaimUsesTheOriginalLimits() {
        final UUID id = accept(NO_LIMITS);
        changeCatalog();

        assertOriginalCatalog(claimGradingJob.claim(jobIdOf(id), "run-1", 1));
    }

    @Test
    void theYmlLimitsStillOverrideTheFrozenDefaults() {
        final UUID id = accept(YML_LIMITS);
        changeCatalog();

        final GradingManifest m = claimGradingJob.claim(jobIdOf(id), "run-1", 1);

        assertThat(m.runner().image()).isEqualTo(GradingProfileTestFixtures.SEED.image());
        assertThat(m.runner().limits().timeoutSec()).isEqualTo(60);
        assertThat(m.runner().limits().memoryMb()).isEqualTo(512);
        assertThat(m.runner().limits().pids()).isEqualTo(GradingProfileTestFixtures.SEED.pids());
    }

    @Test
    void aJobAcceptedAfterTheChangeTakesTheNewCatalog() {
        accept(NO_LIMITS);
        changeCatalog();
        final UUID later = accept(NO_LIMITS);

        final GradingManifest m = claimGradingJob.claim(jobIdOf(later), "run-1", 1);

        assertThat(m.runner().image()).isEqualTo(NEW_IMAGE);
        assertThat(m.runner().limits().pids()).isEqualTo(333);
        assertThat(m.runner().limits().timeoutSec()).isEqualTo(77);
        assertThat(m.runner().limits().memoryMb()).isEqualTo(999);
    }

    @Test
    void aSnapshottedJobStillBuildsWhenItsProfileIsDeactivated() {
        final UUID id = accept(NO_LIMITS);
        jdbcTemplate.update("UPDATE grading_profile SET active = false WHERE id = ?", PROFILE);

        assertOriginalCatalog(claimGradingJob.claim(jobIdOf(id), "run-1", 1));
    }

    @Test
    void anInfraErrorRetryKeepsTheOriginalImageAndLimits() {
        final UUID id = accept(NO_LIMITS);
        final long jobId = jobIdOf(id);
        claimGradingJob.claim(jobId, "run-1", 1);
        changeCatalog();

        assertThat(jobs.retryInfraError(jobId, "run-1")).isEqualTo(1);
        dispatch(id, NO_LIMITS, "run-2");

        assertOriginalCatalog(claimGradingJob.claim(jobId, "run-2", 1));
    }

    @Test
    void aRedispatchKeepsTheOriginalImageAndLimits() {
        final UUID id = accept(NO_LIMITS);
        final long jobId = jobIdOf(id);
        changeCatalog();

        assertThat(jobs.redispatchFromDispatched(jobId)).isEqualTo(1);
        dispatch(id, NO_LIMITS, "run-2");

        assertOriginalCatalog(claimGradingJob.claim(jobId, "run-2", 1));
    }

    @Test
    void aRegradeKeepsTheOriginalImageAndLimits() {
        final UUID id = accept(NO_LIMITS);
        final long jobId = jobIdOf(id);
        claimGradingJob.claim(jobId, "run-1", 1);
        jdbcTemplate.update("INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, "
                + "status) VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', 's1', 'course-1', ?, 'INTERNAL_ERROR')", id, "key-" + id);
        jdbcTemplate.update("UPDATE grading_job SET state = 'COMPLETED' WHERE job_id = ?", jobId);
        changeCatalog();

        assertThat(jobs.regradeInternalError(id)).isEqualTo(1);
        dispatch(id, NO_LIMITS, "run-2");

        assertOriginalCatalog(claimGradingJob.claim(jobId, "run-2", 1));
    }

    private long insertLegacyRow(final UUID id, final String runnerImage) {
        jdbcTemplate.update("INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                + "tests_repo, tests_sha, tests_path, profile_id, state, grading_config, workflow_run_id, "
                + "pipeline_target_id, runner_image) VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                + "'java21-junit', 'DISPATCHED', CAST(? AS jsonb), 'run-1', 1, ?)",
                id, UUID.randomUUID().toString(), SHA, SHA, NO_LIMITS, runnerImage);
        return jobIdOf(id);
    }

    private String toolSnapshotOf(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT CAST(tool_snapshot AS text) FROM grading_job WHERE job_id = ?", String.class, jobId);
    }

    @Test
    void aLegacyRowFreezesImageAndWholeSnapshotAtItsFirstClaim() {
        final long jobId = insertLegacyRow(UUID.randomUUID(), null);
        changeCatalog();

        final GradingManifest m = claimGradingJob.claim(jobId, "run-1", 1);

        assertThat(m.runner().image()).isEqualTo(NEW_IMAGE);
        assertThat(m.runner().limits().pids()).isEqualTo(333);
        assertThat(m.runner().limits().timeoutSec()).isEqualTo(77);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT runner_image FROM grading_job WHERE job_id = ?", String.class, jobId)).isEqualTo(NEW_IMAGE);
        assertThat(jobs.findToolSnapshotJson(jobId)).get().asString()
                .contains("\"tool_version\": \"9.9.9\"", NEW_IMAGE, "\"max_timeout_sec\": 900",
                        "\"max_memory_mb\": 4096", "\"pids\": 333");
    }

    @Test
    void afterItsFirstClaimALegacyRowKeepsImageAndLimitsThroughRetryAndRedispatch() {
        final UUID id = UUID.randomUUID();
        final long jobId = insertLegacyRow(id, null);
        claimGradingJob.claim(jobId, "run-1", 1);
        changeCatalog();

        assertThat(jobs.retryInfraError(jobId, "run-1")).isEqualTo(1);
        dispatch(id, NO_LIMITS, "run-2");
        assertThat(jobs.redispatchFromDispatched(jobId)).isEqualTo(1);
        dispatch(id, NO_LIMITS, "run-3");
        assertOriginalCatalog(claimGradingJob.claim(jobId, "run-3", 1));
    }

    @Test
    void aLegacyRowAlreadyClaimedBeforeThisChangeKeepsTheLegacyBehaviourWithoutBackfill() {
        final String oldImage = "ghcr.io/test/old@sha256:" + "c".repeat(64);
        final long jobId = insertLegacyRow(UUID.randomUUID(), oldImage);
        changeCatalog();

        final GradingManifest m = claimGradingJob.claim(jobId, "run-1", 1);

        assertThat(m.runner().image()).isEqualTo(oldImage);
        assertThat(m.runner().limits().pids()).isEqualTo(333);
        assertThat(toolSnapshotOf(jobId)).isNull();
    }
}
