package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for {@code V31__fix_pipeline_target_backfill_by_executor_kind.sql}
 * (HU-10.2, follow-up of the PR #417 review).
 *
 * <p>V27 pointed every pre-existing job at the default GitHub Actions target,
 * including the ones already dispatched to Jenkins, so the watchdogs
 * ({@code JobTimeoutStep}, {@code JobRunningTimeoutStep}) would cancel against
 * the wrong grader. V31 rewrites only the rows whose target does not match
 * their {@code executor_kind}. Each test stages that post-V27 state by
 * migrating to V30, inserting the jobs and destinations by hand, and then
 * migrating to the latest version to observe the correction.</p>
 */
class V31PipelineTargetBackfillByExecutorKindMigrationIntegrationTest extends AbstractPostgresTest {

    @BeforeEach
    void migrateToV30() {
        flyway(null).clean();
        flyway(MigrationVersion.fromVersion("30")).migrate();
    }

    @Test
    void jenkinsJobsWithoutADefaultDestinationMoveToTheLowestActiveOne() throws Exception {
        final long githubTargetId;
        final long lowestJenkinsId;
        final long otherJenkinsId;
        try (Connection conn = openConnection()) {
            githubTargetId = findDefaultTargetId(conn);
            lowestJenkinsId = insertJenkinsTarget(conn, "Jenkins A", true);
            otherJenkinsId = insertJenkinsTarget(conn, "Jenkins B", true);
            // The state V27 left behind: dispatched to Jenkins, target says Actions.
            insertGradingJob(conn, "11111111-1111-1111-1111-111111111111",
                    "attempt-jenkins-misrouted", "DISPATCHED", "JENKINS", githubTargetId);
            insertGradingJob(conn, "22222222-2222-2222-2222-222222222222",
                    "attempt-jenkins-already-right", "DISPATCHED", "JENKINS", lowestJenkinsId);
            insertGradingJob(conn, "33333333-3333-3333-3333-333333333333",
                    "attempt-actions-already-right", "DISPATCHED", "GITHUB_ACTIONS", githubTargetId);
        }

        migrateToLatest();

        try (Connection conn = openConnection(); Statement stmt = conn.createStatement()) {
            // No JENKINS destination is the default, so the lowest id wins.
            assertThat(pipelineTargetIdOf(stmt, "attempt-jenkins-misrouted"))
                    .isEqualTo(lowestJenkinsId)
                    .isNotEqualTo(otherJenkinsId);
            // Only the target is rewritten: the dispatch data stays.
            assertThat(executorKindOf(stmt, "attempt-jenkins-misrouted")).isEqualTo("JENKINS");
            assertThat(stateOf(stmt, "attempt-jenkins-misrouted")).isEqualTo("DISPATCHED");
            // The rows already pointing at the right destination are left intact.
            assertThat(pipelineTargetIdOf(stmt, "attempt-jenkins-already-right"))
                    .isEqualTo(lowestJenkinsId);
            assertThat(pipelineTargetIdOf(stmt, "attempt-actions-already-right"))
                    .isEqualTo(githubTargetId);
        }
    }

    @Test
    void theDefaultJenkinsDestinationWinsOverTheLowestId() throws Exception {
        final long githubTargetId;
        final long defaultJenkinsId;
        try (Connection conn = openConnection()) {
            githubTargetId = demoteTheGitHubDefault(conn);
            insertJenkinsTarget(conn, "Jenkins lowest id", true);
            defaultJenkinsId = insertJenkinsTarget(conn, "Jenkins default", true);
            promoteAsDefault(conn, defaultJenkinsId);
            insertGradingJob(conn, "44444444-4444-4444-4444-444444444444",
                    "attempt-jenkins-misrouted", "DISPATCHED", "JENKINS", githubTargetId);
        }

        migrateToLatest();

        try (Connection conn = openConnection(); Statement stmt = conn.createStatement()) {
            assertThat(pipelineTargetIdOf(stmt, "attempt-jenkins-misrouted"))
                    .isEqualTo(defaultJenkinsId);
        }
    }

    @Test
    void inactiveJenkinsDestinationsAreNeverChosen() throws Exception {
        final long githubTargetId;
        final long activeJenkinsId;
        try (Connection conn = openConnection()) {
            githubTargetId = findDefaultTargetId(conn);
            insertJenkinsTarget(conn, "Jenkins inactive", false);
            activeJenkinsId = insertJenkinsTarget(conn, "Jenkins active", true);
            insertGradingJob(conn, "55555555-5555-5555-5555-555555555555",
                    "attempt-jenkins-misrouted", "DISPATCHED", "JENKINS", githubTargetId);
        }

        migrateToLatest();

        try (Connection conn = openConnection(); Statement stmt = conn.createStatement()) {
            assertThat(pipelineTargetIdOf(stmt, "attempt-jenkins-misrouted"))
                    .isEqualTo(activeJenkinsId);
        }
    }

    @Test
    void nonJenkinsJobsPointingAtAJenkinsDestinationReturnToTheDefault() throws Exception {
        final long githubTargetId;
        final long jenkinsTargetId;
        try (Connection conn = openConnection()) {
            githubTargetId = findDefaultTargetId(conn);
            jenkinsTargetId = insertJenkinsTarget(conn, "Jenkins active", true);
            // Impossible with V27 alone (it only wrote the Actions default), but the
            // migration makes the state deterministic anyway.
            insertGradingJob(conn, "66666666-6666-6666-6666-666666666666",
                    "attempt-actions-with-jenkins-target", "DISPATCHED", "GITHUB_ACTIONS",
                    jenkinsTargetId);
            insertGradingJob(conn, "77777777-7777-7777-7777-777777777777",
                    "attempt-legacy-without-kind", "DISPATCHED", null, jenkinsTargetId);
            insertGradingJob(conn, "88888888-8888-8888-8888-888888888888",
                    "attempt-legacy-without-kind-at-default", "DISPATCHED", null, githubTargetId);
        }

        migrateToLatest();

        try (Connection conn = openConnection(); Statement stmt = conn.createStatement()) {
            assertThat(pipelineTargetIdOf(stmt, "attempt-actions-with-jenkins-target"))
                    .isEqualTo(githubTargetId);
            assertThat(pipelineTargetIdOf(stmt, "attempt-legacy-without-kind"))
                    .isEqualTo(githubTargetId);
            // The legacy row already at the default destination does not move.
            assertThat(pipelineTargetIdOf(stmt, "attempt-legacy-without-kind-at-default"))
                    .isEqualTo(githubTargetId);
        }
    }

    @Test
    void jenkinsJobsStayIntactWhenNoJenkinsDestinationIsRegistered() throws Exception {
        final long githubTargetId;
        try (Connection conn = openConnection()) {
            githubTargetId = findDefaultTargetId(conn);
            // No JENKINS row in pipeline_target: there is nothing to reassign to, and
            // NULL would violate the NOT NULL V27 already applied. It is a configuration
            // gap (register the destination in HU-10.1 and redispach), not bad data.
            insertGradingJob(conn, "99999999-9999-9999-9999-999999999999",
                    "attempt-jenkins-without-destination", "DISPATCHED", "JENKINS",
                    githubTargetId);
        }

        migrateToLatest();

        try (Connection conn = openConnection(); Statement stmt = conn.createStatement()) {
            assertThat(pipelineTargetIdOf(stmt, "attempt-jenkins-without-destination"))
                    .isEqualTo(githubTargetId);
            assertThat(executorKindOf(stmt, "attempt-jenkins-without-destination"))
                    .isEqualTo("JENKINS");
        }
    }

    private void migrateToLatest() {
        final Flyway flywayToLatest = flyway(null);
        flywayToLatest.migrate();
        assertThat(flywayToLatest.info().current().getVersion().getVersion())
                .isGreaterThanOrEqualTo("31");
    }

    private static Flyway flyway(final MigrationVersion target) {
        final FluentConfiguration configuration = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .cleanDisabled(false);
        if (target != null) {
            configuration.target(target);
        }
        return configuration.load();
    }

    private static long insertJenkinsTarget(
            final Connection conn, final String name, final boolean active) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO pipeline_target (
                    name, kind, repo, workflow, ref, base_url, credential_ref, active, is_default
                ) VALUES (?, 'JENKINS', 'jenkins/grade', 'grade', 'main',
                    'http://jenkins.invalid', 'env:JENKINS_API_TOKEN', ?, FALSE)
                RETURNING id
                """)) {
            ps.setString(1, name);
            ps.setBoolean(2, active);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return rs.getLong(1);
            }
        }
    }

    private static long demoteTheGitHubDefault(final Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement();
                ResultSet rs = stmt.executeQuery(
                        "UPDATE pipeline_target SET is_default = FALSE WHERE is_default "
                                + "RETURNING id")) {
            assertThat(rs.next()).isTrue();
            return rs.getLong(1);
        }
    }

    private static void promoteAsDefault(final Connection conn, final long targetId)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE pipeline_target SET is_default = TRUE WHERE id = ?")) {
            ps.setLong(1, targetId);
            assertThat(ps.executeUpdate()).isEqualTo(1);
        }
    }

    private static void insertGradingJob(
            final Connection conn,
            final String executionId,
            final String attemptId,
            final String state,
            final String executorKind,
            final long pipelineTargetId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO grading_job (
                    execution_id, attempt_id, profile_id,
                    source_repo, source_sha, tests_repo, tests_sha, tests_path,
                    state, executor_kind, pipeline_target_id
                ) VALUES (?::uuid, ?, 'java21-junit', 'utn-tpi/sub-1',
                    'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
                    'utn-tpi/tests',
                    'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb',
                    'tp1/grading.yml', ?, ?, ?)
                """)) {
            ps.setString(1, executionId);
            ps.setString(2, attemptId);
            ps.setString(3, state);
            if (executorKind == null) {
                ps.setNull(4, Types.VARCHAR);
            } else {
                ps.setString(4, executorKind);
            }
            ps.setLong(5, pipelineTargetId);
            ps.executeUpdate();
        }
    }

    private static long pipelineTargetIdOf(final Statement stmt, final String attemptId)
            throws SQLException {
        try (ResultSet rs = stmt.executeQuery(
                "SELECT pipeline_target_id FROM grading_job WHERE attempt_id = '"
                        + attemptId + "'")) {
            assertThat(rs.next()).isTrue();
            return rs.getLong("pipeline_target_id");
        }
    }

    private static String executorKindOf(final Statement stmt, final String attemptId)
            throws SQLException {
        try (ResultSet rs = stmt.executeQuery(
                "SELECT executor_kind FROM grading_job WHERE attempt_id = '" + attemptId + "'")) {
            assertThat(rs.next()).isTrue();
            return rs.getString("executor_kind");
        }
    }

    private static String stateOf(final Statement stmt, final String attemptId)
            throws SQLException {
        try (ResultSet rs = stmt.executeQuery(
                "SELECT state FROM grading_job WHERE attempt_id = '" + attemptId + "'")) {
            assertThat(rs.next()).isTrue();
            return rs.getString("state");
        }
    }

    private static long findDefaultTargetId(final Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement();
                ResultSet rs = stmt.executeQuery(
                        "SELECT id FROM pipeline_target WHERE is_default = TRUE")) {
            assertThat(rs.next()).isTrue();
            return rs.getLong(1);
        }
    }

    private static Connection openConnection() throws SQLException {
        return DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }
}
