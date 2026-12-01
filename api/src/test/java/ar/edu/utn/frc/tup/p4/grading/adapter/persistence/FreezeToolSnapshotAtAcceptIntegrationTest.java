package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunDraft;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.executions.domain.port.DryRunRegistry;
import ar.edu.utn.frc.tup.p4.executions.domain.port.GradingJobRegistry;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshotUnreadableException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * HU-12.3-T2: the job insert of an accepted evaluation (normal and dry-run) freezes the catalog profile in
 * {@code tool_snapshot} and {@code runner_image} in the same row. Each test rolls back, so the seeded
 * profile is restored for the other classes sharing the database.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Transactional
class FreezeToolSnapshotAtAcceptIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String PROFILE = "java21-junit";

    private static final String NEW_IMAGE = "ghcr.io/test/runner@sha256:" + "d".repeat(64);

    private static final String SHA = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    private static final GradingInputs INPUTS = new GradingInputs(new RepoRef("org/student", SHA),
            new RepoRef("org/private-tests", SHA), "challenges/ej1");

    @Autowired
    private GradingJobRegistry jobRegistry;

    @Autowired
    private DryRunRegistry dryRunRegistry;

    @Autowired
    private PendingGradingJobsAdapter pendingJobs;

    @Autowired
    private GradingJobRepository jobs;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @PersistenceContext
    private EntityManager entityManager;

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

    private void changeCatalog(final String toolVersion) {
        jdbcTemplate.update("UPDATE grading_profile SET image = ?, tool_version = ?, cpus = 3.50, pids = 333,"
                        + " default_timeout_sec = 77, default_memory_mb = 999, max_timeout_sec = 900,"
                        + " max_memory_mb = 4096, timeout_options_sec = '[77, 900]'::jsonb,"
                        + " memory_options_mb = '[999, 4096]'::jsonb WHERE id = ?",
                NEW_IMAGE, toolVersion, PROFILE);
    }

    private ToolSnapshot expectedSnapshot(final String toolVersion) {
        return new ToolSnapshot(NEW_IMAGE, toolVersion, new BigDecimal("3.50"), 333, 77, 999, 900, 4096, "JAVA");
    }

    private GradingJobEntity reload(final UUID executionId) {
        entityManager.flush();
        entityManager.clear();
        return jobs.findAll().stream().filter(j -> executionId.equals(j.getExecutionId())).findFirst()
                .orElseThrow();
    }

    @Test
    void anAcceptedExecutionFreezesTheProfileInTheSameInsert() {
        changeCatalog("9.9.9");
        final UUID id = UUID.randomUUID();

        jobRegistry.insertPendingJob(id, "att-1", PROFILE, INPUTS, TestOrganizationIds.ORGANIZATION_ID);

        final GradingJobEntity job = reload(id);
        assertThat(job.toolSnapshot()).isEqualTo(expectedSnapshot("9.9.9"));
        assertThat(job.getRunnerImage()).isEqualTo(NEW_IMAGE);
    }

    @Test
    void anAcceptedExecutionWithAnEvaluationRefFreezesTheProfile() {
        changeCatalog("9.9.9");
        final UUID id = UUID.randomUUID();

        jobRegistry.insertPendingJob(id, "att-2", PROFILE, INPUTS, "ref-1", TestOrganizationIds.ORGANIZATION_ID);

        final GradingJobEntity job = reload(id);
        assertThat(job.toolSnapshot()).isEqualTo(expectedSnapshot("9.9.9"));
        assertThat(job.getRunnerImage()).isEqualTo(NEW_IMAGE);
    }

    @Test
    void aProfileWithoutToolVersionFreezesANullVersion() {
        changeCatalog(null);
        final UUID id = UUID.randomUUID();

        jobRegistry.insertPendingJob(id, "att-3", PROFILE, INPUTS, TestOrganizationIds.ORGANIZATION_ID);

        final GradingJobEntity job = reload(id);
        assertThat(job.toolSnapshot()).isEqualTo(expectedSnapshot(null));
        assertThat(jdbcTemplate.queryForObject("SELECT (tool_snapshot ->> 'tool_version') IS NULL"
                + " AND (tool_snapshot ->> 'timeout_sec') = '77' FROM grading_job WHERE execution_id = ?",
                Boolean.class, id)).isTrue();
    }

    @Test
    void aDryRunFreezesTheProfileInTheSameInsert() {
        changeCatalog("9.9.9");
        final UUID id = UUID.randomUUID();

        dryRunRegistry.insertPending(new DryRunDraft(
                id,
                PROFILE,
                INPUTS,
                "{}",
                "a".repeat(64),
                "teacher-1",
                TestOrganizationIds.ORGANIZATION_ID
        ));

        final GradingJobEntity job = reload(id);
        assertThat(job.toolSnapshot()).isEqualTo(expectedSnapshot("9.9.9"));
        assertThat(job.getRunnerImage()).isEqualTo(NEW_IMAGE);
    }

    private long acceptAndFlush() {
        final UUID id = UUID.randomUUID();
        jobRegistry.insertPendingJob(id, "att-" + id, PROFILE, INPUTS, TestOrganizationIds.ORGANIZATION_ID);
        entityManager.flush();
        return jdbcTemplate.queryForObject("SELECT job_id FROM grading_job WHERE execution_id = ?", Long.class, id);
    }

    @Test
    void theCoordinatorReadsTheFrozenSnapshotAndProfileOfThePendingJob() {
        changeCatalog("9.9.9");
        final long jobId = acceptAndFlush();

        final GradingJob job = pendingJobs.claim(jobId, 0, 0).orElseThrow();

        assertThat(job.getToolSnapshot()).isEqualTo(expectedSnapshot("9.9.9"));
        assertThat(job.getProfileId()).isEqualTo(PROFILE);
    }

    @Test
    void aLegacyPendingRowReachesTheCoordinatorWithoutSnapshot() {
        final long jobId = acceptAndFlush();
        jdbcTemplate.update("UPDATE grading_job SET tool_snapshot = NULL WHERE job_id = ?", jobId);

        final GradingJob job = pendingJobs.claim(jobId, 0, 0).orElseThrow();

        assertThat(job.getToolSnapshot()).isNull();
    }

    private void corruptSnapshot(final long jobId) {
        jdbcTemplate.update("UPDATE grading_job SET tool_snapshot = ?::jsonb WHERE job_id = ?",
                "{\"image\":\"" + NEW_IMAGE + "\",\"cpus\":2.00,\"pids\":512,\"timeout_sec\":120,"
                        + "\"memory_mb\":1024}", jobId);
    }

    @Test
    void aSnapshotMissingTheMaximaFailsLoudlyInsteadOfDefaultingToZero() {
        final long jobId = acceptAndFlush();
        corruptSnapshot(jobId);

        final GradingJob job = pendingJobs.claim(jobId, 0, 0).orElseThrow();

        assertThatThrownBy(job::getToolSnapshot)
                .isInstanceOf(ToolSnapshotUnreadableException.class)
                .hasMessageContaining("max_timeout_sec");
    }

    @Test
    void aMalformedSnapshotDoesNotBreakTheListingOfTheOtherPendingJobs() {
        changeCatalog("9.9.9");
        final long good1 = acceptAndFlush();
        final long bad = acceptAndFlush();
        final long good2 = acceptAndFlush();
        corruptSnapshot(bad);
        // The shared database may hold other PENDING rows: list them all.
        final List<GradingJob> listed = pendingJobs.fetchPending(1000);

        assertThat(listed).extracting(GradingJob::getJobId).contains(good1, bad, good2);
        final GradingJob goodJob = listed.stream().filter(j -> j.getJobId() == good1).findFirst().orElseThrow();
        assertThat(goodJob.getToolSnapshot()).isEqualTo(expectedSnapshot("9.9.9"));
    }
}
