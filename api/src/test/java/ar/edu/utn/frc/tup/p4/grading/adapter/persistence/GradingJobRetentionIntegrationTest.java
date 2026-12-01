package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.adapter.RetentionProperties;
import ar.edu.utn.frc.tup.p4.grading.adapter.RetentionSweeper;
import ar.edu.utn.frc.tup.p4.grading.usecase.RetentionPolicy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import javax.sql.DataSource;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU-1.2-T6 and Issue #568 against real PostgreSQL: the sweep stamps the
 * retention deadline of the terminal jobs still missing it and releases the
 * tarballs of the jobs whose window already closed, leaving the row, its state
 * and its result in place, and keeps at it in bounded batch transactions under
 * a PostgreSQL advisory lock until the pending backlog drains.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GradingJobRetentionIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final Duration WINDOW = Duration.ofDays(7);
    private static final long HOUR = 3_600L;
    private static final long DAY = 86_400L;

    @Autowired
    private GradingJobRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private Clock clock;

    private RetentionSweeper sweeper;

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
        jdbcTemplate.update("DELETE FROM outbox_messages");
        jdbcTemplate.update("DELETE FROM grading_job");
        jdbcTemplate.update("DELETE FROM executions");
        sweeper = new RetentionSweeper(repository, new RetentionPolicy(WINDOW), clock,
                new RetentionProperties(true, WINDOW, Duration.ofDays(30), 3_600_000L, 100),
                (cutoff, limit) -> 0, transactionManager);
    }

    @Test
    void stampsTheDeadlineOfATerminalJobFromItsCompletedAt() {
        final Instant anchor = secondsAgo(HOUR);
        final long jobId = insertJob("COMPLETED", anchor, anchor.minusSeconds(120), anchor.minusSeconds(60),
                new byte[] {1}, new byte[] {2});

        sweeper.runCycle();

        assertThat(retentionUntilOf(jobId)).isEqualTo(anchor.plus(WINDOW));
        assertThat(stateOf(jobId)).isEqualTo("COMPLETED");
    }

    @Test
    void fallsBackToTheLastLifecycleMarkWhenCompletedAtIsNull() {
        final Instant anchor = secondsAgo(HOUR);
        final long jobId = insertJob("TIMED_OUT", null, anchor, anchor.minusSeconds(60),
                new byte[] {1}, new byte[] {2});

        sweeper.runCycle();

        assertThat(retentionUntilOf(jobId)).isEqualTo(anchor.plus(WINDOW));
    }

    @Test
    void leavesANonTerminalJobWithoutADeadline() {
        final long jobId = insertJob("RUNNING", null, secondsAgo(HOUR), secondsAgo(2 * HOUR),
                new byte[] {1}, new byte[] {2});

        sweeper.runCycle();

        assertThat(retentionUntilColumn(jobId)).isNull();
        assertThat(tarball(jobId, "source_tarball")).isNotNull();
        assertThat(tarball(jobId, "tests_tarball")).isNotNull();
        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
    }

    @Test
    void doesNotRestampAJobThatAlreadyCarriesADeadline() {
        final Instant alreadyStamped = Instant.now().plusSeconds(HOUR).truncatedTo(ChronoUnit.SECONDS);
        final long jobId = insertJob("COMPLETED", secondsAgo(2 * HOUR), null, null,
                new byte[] {1}, new byte[] {2});
        stampDirectly(jobId, alreadyStamped);

        sweeper.runCycle();

        assertThat(retentionUntilOf(jobId)).isEqualTo(alreadyStamped);
    }

    @Test
    void purgesTheTarballsOfAJobOnceItsWindowClosed() {
        final Instant anchor = secondsAgo(30 * DAY);
        final long jobId = insertJob("COMPLETED", anchor, null, null, new byte[] {1}, new byte[] {2});

        sweeper.runCycle();

        assertThat(retentionUntilOf(jobId)).isEqualTo(anchor.plus(WINDOW));
        assertThat(tarball(jobId, "source_tarball")).isNull();
        assertThat(tarball(jobId, "tests_tarball")).isNull();
        assertThat(stateOf(jobId)).isEqualTo("COMPLETED");
    }

    @Test
    void keepsTheTarballsWhileTheWindowIsOpen() {
        final long jobId = insertJob("COMPLETED", secondsAgo(HOUR), null, null,
                new byte[] {1}, new byte[] {2});

        sweeper.runCycle();

        assertThat(tarball(jobId, "source_tarball")).isNotNull();
        assertThat(tarball(jobId, "tests_tarball")).isNotNull();
    }

    @Test
    void releasesEachTarballPairOnlyOnce() {
        final Instant anchor = secondsAgo(30 * DAY);
        final long jobId = insertJob("COMPLETED", anchor, null, null, new byte[] {1}, new byte[] {2});

        sweeper.runCycle();
        sweeper.runCycle();

        assertThat(retentionUntilOf(jobId)).isEqualTo(anchor.plus(WINDOW));
        assertThat(tarball(jobId, "source_tarball")).isNull();
        assertThat(tarball(jobId, "tests_tarball")).isNull();
    }

    @Test
    void drainsAllPendingJobsInOneCycleDespiteASmallBatch() {
        sweeper = new RetentionSweeper(repository, new RetentionPolicy(WINDOW), clock,
                new RetentionProperties(true, WINDOW, Duration.ofDays(30), 3_600_000L, 1),
                (cutoff, limit) -> 0, transactionManager);
        final Instant anchor = secondsAgo(30 * DAY);
        final long first = insertJob("COMPLETED", anchor, null, null, new byte[] {1}, new byte[] {2});
        final long second = insertJob("INFRA_FAILED", anchor, null, null, new byte[] {3}, new byte[] {4});

        sweeper.runCycle();

        assertThat(retentionUntilOf(first)).isEqualTo(anchor.plus(WINDOW));
        assertThat(retentionUntilOf(second)).isEqualTo(anchor.plus(WINDOW));
    }

    @Test
    void doesNotPurgeANonTerminalJobThatCarriesADeadline() {
        final long jobId = insertJob("RUNNING", null, secondsAgo(HOUR), secondsAgo(2 * HOUR),
                new byte[] {1}, new byte[] {2});
        stampDirectly(jobId, secondsAgo(HOUR));

        sweeper.runCycle();

        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
        assertThat(tarball(jobId, "source_tarball")).isNotNull();
        assertThat(tarball(jobId, "tests_tarball")).isNotNull();
    }

    /** Issue #568: when another replica holds the retention advisory lock, runCycle skips work. */
    @Test
    void skipsSweepWhenAnotherReplicaHoldsRetentionAdvisoryLock() throws Exception {
        final Instant anchor = secondsAgo(30 * DAY);
        final long jobId = insertJob("COMPLETED", anchor, null, null, new byte[] {1}, new byte[] {2});

        try (Connection otherReplica = dataSource.getConnection();
             PreparedStatement lockStmt = otherReplica.prepareStatement("SELECT pg_try_advisory_lock(?)");
             PreparedStatement unlockStmt = otherReplica.prepareStatement("SELECT pg_advisory_unlock(?)")) {
            lockStmt.setLong(1, RetentionSweeper.RETENTION_LOCK_KEY);
            try (ResultSet rs = lockStmt.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getBoolean(1)).isTrue();
            }

            try {
                sweeper.runCycle();

                assertThat(retentionUntilColumn(jobId)).isNull();
                assertThat(tarball(jobId, "source_tarball")).isNotNull();
                assertThat(tarball(jobId, "tests_tarball")).isNotNull();
            } finally {
                unlockStmt.setLong(1, RetentionSweeper.RETENTION_LOCK_KEY);
                unlockStmt.executeQuery().close();
            }
        }

        sweeper.runCycle();

        assertThat(retentionUntilOf(jobId)).isEqualTo(anchor.plus(WINDOW));
        assertThat(tarball(jobId, "source_tarball")).isNull();
        assertThat(tarball(jobId, "tests_tarball")).isNull();
    }

    private long insertJob(final String state, final Instant completedAt, final Instant claimedAt,
                           final Instant dispatchedAt, final byte[] source, final byte[] tests) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, completed_at, "
                        + "claimed_at, dispatched_at, source_tarball, tests_tarball, "
                        + "pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', ?, ?, ?, ?, ?, ?, 1)",
                executionId, "attempt-" + executionId, SHA, SHA, state, timestamp(completedAt),
                timestamp(claimedAt), timestamp(dispatchedAt), source, tests);
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?::uuid", Long.class, executionId);
    }

    private void stampDirectly(final long jobId, final Instant retentionUntil) {
        jdbcTemplate.update("UPDATE grading_job SET retention_until = ? WHERE job_id = ?",
                timestamp(retentionUntil), jobId);
    }

    private static OffsetDateTime timestamp(final Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant secondsAgo(final long seconds) {
        return Instant.now().minusSeconds(seconds).truncatedTo(ChronoUnit.SECONDS);
    }

    private OffsetDateTime retentionUntilColumn(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT retention_until FROM grading_job WHERE job_id = ?", OffsetDateTime.class, jobId);
    }

    private Instant retentionUntilOf(final long jobId) {
        return retentionUntilColumn(jobId).toInstant();
    }

    private byte[] tarball(final long jobId, final String column) {
        return jdbcTemplate.queryForObject(
                "SELECT " + column + " FROM grading_job WHERE job_id = ?", byte[].class, jobId);
    }

    private String stateOf(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT state FROM grading_job WHERE job_id = ?", String.class, jobId);
    }
}
