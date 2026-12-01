package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingMaterialSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU-3.1-T2 against real PostgreSQL: the stored tarballs come back byte for
 * byte, a missing job or a NULL column is empty, and reading never writes.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GradingMaterialSourceIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    private static final byte[] SOURCE = {0, 1, 2, (byte) 0xFF, 42, 0};
    private static final byte[] TESTS = {9, 8, 7, (byte) 0x80, 0, 1};

    @Autowired
    private GradingMaterialSource material;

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
    void theOwnerRunGetsTheStoredSourceBytes() {
        final long jobId = insertJob("RUNNING", "run-1", SOURCE, TESTS);

        assertThat(material.source(jobId, "run-1")).contains(SOURCE);
    }

    @Test
    void theOwnerRunGetsTheStoredTestsBytes() {
        final long jobId = insertJob("RUNNING", "run-1", SOURCE, TESTS);

        assertThat(material.tests(jobId, "run-1")).contains(TESTS);
    }

    @Test
    void anotherRunGetsNothing() {
        final long jobId = insertJob("RUNNING", "run-1", SOURCE, TESTS);

        assertThat(material.source(jobId, "run-2")).isEmpty();
        assertThat(material.tests(jobId, "run-2")).isEmpty();
    }

    @Test
    void aDispatchedUnclaimedJobServesNothing() {
        final long jobId = insertJob("DISPATCHED", null, SOURCE, TESTS);

        assertThat(material.source(jobId, "run-1")).isEmpty();
        assertThat(material.tests(jobId, "run-1")).isEmpty();
    }

    @Test
    void pendingAndTerminalJobsServeNothingEvenToTheirClaimant() {
        for (String state : new String[] {"PENDING", "COMPLETED", "INFRA_FAILED", "TIMED_OUT"}) {
            final long jobId = insertJob(state, "run-1", SOURCE, TESTS);

            assertThat(material.source(jobId, "run-1")).as(state).isEmpty();
            assertThat(material.tests(jobId, "run-1")).as(state).isEmpty();
        }
    }

    @Test
    void aMissingJobIsEmpty() {
        assertThat(material.source(999_999L, "run-1")).isEmpty();
        assertThat(material.tests(999_999L, "run-1")).isEmpty();
    }

    @Test
    void aNullColumnIsEmpty() {
        final long jobId = insertJob("RUNNING", "run-1", null, null);

        assertThat(material.source(jobId, "run-1")).isEmpty();
        assertThat(material.tests(jobId, "run-1")).isEmpty();
    }

    @Test
    void rejectedAndAcceptedReadsDoNotChangeStateOrClaim() {
        final long running = insertJob("RUNNING", "run-1", SOURCE, TESTS);
        final long dispatched = insertJob("DISPATCHED", null, SOURCE, TESTS);

        material.source(running, "run-1");
        material.tests(running, "run-2");
        material.source(dispatched, "run-1");
        material.tests(dispatched, "run-1");

        assertThat(stateOf(running)).isEqualTo("RUNNING");
        assertThat(claimOf(running)).isEqualTo("run-1");
        assertThat(stateOf(dispatched)).isEqualTo("DISPATCHED");
        assertThat(claimOf(dispatched)).isNull();
    }

    private String stateOf(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT state FROM grading_job WHERE job_id = ?", String.class, jobId);
    }

    private String claimOf(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT claimed_run_id FROM grading_job WHERE job_id = ?", String.class, jobId);
    }

    private long insertJob(final String state, final String claimedRunId, final byte[] source,
                           final byte[] tests) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, claimed_run_id, "
                        + "source_tarball, tests_tarball, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', ?, ?, ?, ?, 1)",
                executionId, "attempt-" + executionId, SHA, SHA, state, claimedRunId, source, tests);
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?::uuid",
                Long.class, executionId);
    }
}
