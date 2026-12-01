package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.domain.ChallengeRef;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for {@link DryRunChallengeLimitAdapter} and queries (HU-9.4-T1).
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DryRunChallengeLimitAdapterIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "1111111111111111111111111111111111111111";
    private static final String REPO_A = "utn-frc/challenge-a";
    private static final String PATH_A = "tp1/grading.yml";
    private static final ChallengeRef CHALLENGE_A = new ChallengeRef(REPO_A, PATH_A);

    private static final String REPO_B = "utn-frc/challenge-b";
    private static final String PATH_B = "tp2/grading.yml";
    private static final ChallengeRef CHALLENGE_B = new ChallengeRef(REPO_B, PATH_B);

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private GradingJobRepository repository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private DryRunChallengeLimitAdapter adapter;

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
        adapter = new DryRunChallengeLimitAdapter(repository);
    }

    @Test
    @DisplayName("Limit queries compare tests_repo with plain equality served by the organization challenge index")
    void limitQueriesUseThePlainEqualityIndexCondition() {
        final List<String> methods = List.of(
                "countOrganizationInFlightDryRuns", "countOrganizationDryRunsInWindow",
                "findOldestOrganizationDryRunCreatedAtInWindow");
        int explained = 0;
        for (final Method method : GradingJobRepository.class.getDeclaredMethods()) {
            if (!methods.contains(method.getName())) {
                continue;
            }
            final String sql = method.getAnnotation(Query.class).value();
            assertThat(sql).as(method.getName()).doesNotContainIgnoringCase("lower(");
            if (method.getName().equals("countOrganizationInFlightDryRuns")) {
                // The planner is free to serve the in-flight count from the state index, which
                // is even more selective; only the plain equality is pinned for it.
                continue;
            }
            explained++;

            final String literal = sql
                    .replace(":organizationId", "'" + TestOrganizationIds.ORGANIZATION_ID + "'")
                    .replace(":testsRepo", "'" + REPO_A + "'")
                    .replace(":testsPath", "'" + PATH_A + "'")
                    .replace(":states", "('PENDING')")
                    .replace(":since", "now()");
            // A LOWER() comparison can still scan the whole index, but only plain equality
            // shows up as an index condition on tests_repo.
            assertThat(explainWithoutSeqScan(literal)).as(method.getName())
                    .contains("idx_grading_job_organization_challenge")
                    .containsPattern("Index Cond:.*tests_repo = ");
        }
        assertThat(explained).isEqualTo(2);
    }

    private String explainWithoutSeqScan(final String query) {
        return jdbcTemplate.execute((Connection con) -> {
            final boolean autoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try (Statement st = con.createStatement()) {
                st.execute("SET LOCAL enable_seqscan = off");
                // On an empty table the planner may pick the other index led by organization_id; hiding it
                // inside a rolled back transaction pins whether the challenge index can serve the query.
                st.execute("DROP INDEX idx_grading_job_organization_state_job");
                final List<String> lines = new ArrayList<>();
                try (ResultSet rs = st.executeQuery("EXPLAIN " + query)) {
                    while (rs.next()) {
                        lines.add(rs.getString(1));
                    }
                }
                return String.join("\n", lines);
            } finally {
                con.rollback();
                con.setAutoCommit(autoCommit);
            }
        });
    }

    @Test
    @DisplayName("Acquires advisory lock on challenge tuple without failure")
    void acquiresAdvisoryLock() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            adapter.acquireChallengeLock(CHALLENGE_A, TestOrganizationIds.ORGANIZATION_ID);
            adapter.acquireChallengeLock(CHALLENGE_B, TestOrganizationIds.ORGANIZATION_ID);
        });
    }

    @Test
    @DisplayName("Counts only in-flight dry-runs and ignores terminal states, real jobs and other challenges")
    void countsInFlightDryRunsCorrectly() {
        final Instant now = Instant.now();
        // In-flight dry runs for Challenge A
        insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.PENDING.name(), true, now);
        insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.DISPATCHED.name(), true, now);
        insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.RUNNING.name(), true, now);

        // Terminal dry runs for Challenge A
        insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.COMPLETED.name(), true, now);
        insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.INFRA_FAILED.name(), true, now);
        insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.TIMED_OUT.name(), true, now);

        // Real job (is_dry_run = false) in RUNNING state
        insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.RUNNING.name(), false, now);

        // Dry run for Challenge B
        insertJob(UUID.randomUUID(), REPO_B, PATH_B, GradingJobState.RUNNING.name(), true, now);

        final long inFlightA = adapter.countInFlight(CHALLENGE_A, TestOrganizationIds.ORGANIZATION_ID);
        final long inFlightB = adapter.countInFlight(CHALLENGE_B, TestOrganizationIds.ORGANIZATION_ID);

        assertThat(inFlightA).isEqualTo(3L);
        assertThat(inFlightB).isEqualTo(1L);
    }

    @Test
    @DisplayName("Counts dry-runs in window and ignores outside window, real jobs and other challenges")
    void countsDryRunsInWindowCorrectly() {
        final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        final Instant windowStart = now.minus(Duration.ofHours(1));

        // 10 dry-runs inside window for Challenge A
        for (int i = 0; i < 10; i++) {
            insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.COMPLETED.name(),
                    true, windowStart.plus(Duration.ofMinutes(i * 5 + 1)));
        }

        // 1 dry-run before window for Challenge A
        insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.COMPLETED.name(),
                true, windowStart.minus(Duration.ofMinutes(10)));

        // 1 real job inside window for Challenge A
        insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.COMPLETED.name(),
                false, now.minus(Duration.ofMinutes(5)));

        // 2 dry-runs inside window for Challenge B
        insertJob(UUID.randomUUID(), REPO_B, PATH_B, GradingJobState.COMPLETED.name(),
                true, now.minus(Duration.ofMinutes(2)));
        insertJob(UUID.randomUUID(), REPO_B, PATH_B, GradingJobState.COMPLETED.name(),
                true, now.minus(Duration.ofMinutes(1)));

        assertThat(adapter.countInWindow(CHALLENGE_A, windowStart,
                TestOrganizationIds.ORGANIZATION_ID)).isEqualTo(10L);
        assertThat(adapter.countInWindow(CHALLENGE_B, windowStart,
                TestOrganizationIds.ORGANIZATION_ID)).isEqualTo(2L);
    }

    @Test
    @DisplayName("Finds oldest dry-run created_at in the window")
    void findsOldestDryRunInWindow() {
        final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        final Instant windowStart = now.minus(Duration.ofHours(1));

        final Instant oldestInWindow = windowStart.plus(Duration.ofMinutes(10));
        final Instant newerInWindow = windowStart.plus(Duration.ofMinutes(30));

        // Outside window
        insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.COMPLETED.name(),
                true, windowStart.minus(Duration.ofMinutes(5)));
        // Inside window
        insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.COMPLETED.name(),
                true, oldestInWindow);
        insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.COMPLETED.name(),
                true, newerInWindow);

        final Optional<Instant> oldest = adapter.findOldestInWindow(CHALLENGE_A, windowStart,
                TestOrganizationIds.ORGANIZATION_ID);

        assertThat(oldest).isPresent();
        assertThat(oldest.get()).isCloseTo(oldestInWindow, org.assertj.core.api.Assertions.within(50, ChronoUnit.MILLIS));
    }

    @Test
    @DisplayName("Counts and oldest lookup match a ChallengeRef given with any casing of tests_repo (rows are stored lowercase)")
    void countsAndOldestLookupMatchAnyCasingOfTheChallengeRef() {
        final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        final Instant windowStart = now.minus(Duration.ofHours(1));

        final Instant oldestInWindow = windowStart.plus(Duration.ofMinutes(5));
        final Instant newerInWindow = windowStart.plus(Duration.ofMinutes(25));

        // In-flight jobs (the write path stores tests_repo in lowercase)
        insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.PENDING.name(), true, now);
        insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.RUNNING.name(), true, now);

        // Completed jobs inside window
        insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.COMPLETED.name(), true, oldestInWindow);
        insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.COMPLETED.name(), true, newerInWindow);

        // ChallengeRef with mixed casing should normalize and match all
        final ChallengeRef mixedCasingChallenge = new ChallengeRef("Utn-FRC/CHALLENGE-A", PATH_A);

        final long inFlight = adapter.countInFlight(mixedCasingChallenge, TestOrganizationIds.ORGANIZATION_ID);
        // 2 in-flight (PENDING + RUNNING)
        assertThat(inFlight).isEqualTo(2L);

        // 4 total dry-runs inside window
        final long inWindow = adapter.countInWindow(mixedCasingChallenge, windowStart,
                TestOrganizationIds.ORGANIZATION_ID);
        assertThat(inWindow).isEqualTo(4L);

        final Optional<Instant> oldest = adapter.findOldestInWindow(mixedCasingChallenge, windowStart,
                TestOrganizationIds.ORGANIZATION_ID);
        assertThat(oldest).isPresent();
        assertThat(oldest.get()).isCloseTo(oldestInWindow, org.assertj.core.api.Assertions.within(50, ChronoUnit.MILLIS));
    }

    private void insertJob(final UUID executionId, final String repo, final String path,
                           final String state, final boolean dryRun, final Instant createdAt) {
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, is_dry_run, "
                        + "draft_config, config_sha256, created_at, updated_at, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/repo', ?, ?, ?, ?, 'java21-junit', ?, ?, ?, ?, ?, ?, 1)",
                executionId, executionId.toString(), SHA, repo, SHA, path, state, dryRun,
                dryRun ? "{}" : null, dryRun ? "b".repeat(64) : null,
                Timestamp.from(createdAt), Timestamp.from(createdAt));
    }
}
