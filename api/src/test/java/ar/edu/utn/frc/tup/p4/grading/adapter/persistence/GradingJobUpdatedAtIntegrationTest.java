package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #462 against real PostgreSQL: {@code grading_job.updated_at} is not a
 * second {@code created_at} — every native UPDATE of {@link GradingJobRepository}
 * stamps it with the database clock, so the column is the last touch of the row.
 *
 * <p>The insert freezes {@code created_at} and {@code updated_at} one hour in
 * the past, so a stamp of the current clock is unmistakable and the assertion
 * does not depend on sub-second timing between two writes within the same
 * second.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GradingJobUpdatedAtIntegrationTest extends AbstractPostgresMigrationTest {

    /** Any 40-hex sha; validation lives in HU-1.1, not here. */
    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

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
    void setUp() {
        jdbcTemplate.update("DELETE FROM grading_job");
    }

    @Test
    void aNativeUpdateAdvancesUpdatedAtPastTheFrozenInsert() {
        final Instant stale = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        final long jobId = insertStaleJob("PENDING", stale);

        final int affected = repository.markDispatched(jobId, new byte[] {1}, new byte[] {2},
                "{\"grading\":true}", null, 1L, null, Instant.now());

        assertThat(affected).isEqualTo(1);
        assertThat(stateOf(jobId)).isEqualTo("DISPATCHED");
        assertThat(updatedAtOf(jobId)).isAfter(stale);
        assertThat(createdAtOf(jobId)).isEqualTo(stale);
    }

    @Test
    void aSecondNativeUpdateKeepsAdvancingUpdatedAt() {
        final Instant stale = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        final long jobId = insertStaleJob("PENDING", stale);

        repository.incrementRetryCount(jobId, 1_000L);
        final Instant afterRetry = updatedAtOf(jobId);

        repository.markInfraFailed(jobId, Instant.now());

        assertThat(updatedAtOf(jobId)).isAfter(afterRetry);
    }

    @Test
    void parkingAnActiveDispatchAdvancesUpdatedAtWithoutSpendingAttempts() {
        final Instant stale = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        final long jobId = insertStaleJob("PENDING", stale);

        assertThat(repository.parkPendingJob(jobId, 30_000L)).isEqualTo(1);

        assertThat(updatedAtOf(jobId)).isAfter(stale);
        assertThat(createdAtOf(jobId)).isEqualTo(stale);
        assertThat(stateOf(jobId)).isEqualTo("PENDING");
        assertThat(jdbcTemplate.queryForMap(
                "SELECT retry_count, dispatch_retry_count, next_retry_at FROM grading_job WHERE job_id = ?", jobId))
                .containsEntry("retry_count", 0)
                .containsEntry("dispatch_retry_count", 0)
                .hasEntrySatisfying("next_retry_at", value -> assertThat(value).isNotNull());
    }

    private long insertStaleJob(final String state, final Instant stale) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, "
                        + "created_at, updated_at, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', ?, ?, ?, 1)",
                executionId, "attempt-" + executionId, SHA, SHA, state,
                Timestamp.from(stale), Timestamp.from(stale));
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?::uuid", Long.class, executionId);
    }

    private Instant updatedAtOf(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT updated_at FROM grading_job WHERE job_id = ?", Timestamp.class, jobId).toInstant();
    }

    private Instant createdAtOf(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT created_at FROM grading_job WHERE job_id = ?", Timestamp.class, jobId).toInstant();
    }

    private String stateOf(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT state FROM grading_job WHERE job_id = ?", String.class, jobId);
    }
}
