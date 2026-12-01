package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for {@code V39__lowercase_tests_repo.sql} (issue #552).
 *
 * <p>Each test stages the pre-V39 state by migrating to V36 and inserting rows
 * with mixed-case {@code tests_repo} by hand, then migrates to the latest
 * version to observe the back-fill.</p>
 */
class V39LowercaseTestsRepoMigrationIntegrationTest extends AbstractPostgresTest {

    private static final String PATH = "tp1/grading.yml";

    @BeforeEach
    void migrateToV36() {
        flyway(null).clean();
        flyway(MigrationVersion.fromVersion("36")).migrate();
    }

    @Test
    void gradingJobsAreBackfilledToLowerCase() throws Exception {
        try (Connection conn = openConnection()) {
            insertGradingJob(conn, "11111111-1111-1111-1111-111111111111", "att-upper", "UTN-FRC/Tests");
            insertGradingJob(conn, "22222222-2222-2222-2222-222222222222", "att-lower", "utn-frc/tests");
        }

        flyway(null).migrate();

        try (Connection conn = openConnection(); Statement stmt = conn.createStatement()) {
            assertThat(strings(stmt, "SELECT tests_repo FROM grading_job ORDER BY attempt_id"))
                    .containsExactly("utn-frc/tests", "utn-frc/tests");
            // Only tests_repo changes: the source repository keeps its capitalization.
            assertThat(strings(stmt, "SELECT source_repo FROM grading_job WHERE attempt_id = 'att-upper'"))
                    .containsExactly("Student/Repo");
        }
    }

    @Test
    void assignmentsAreBackfilledToLowerCase() throws Exception {
        try (Connection conn = openConnection()) {
            insertAssignment(conn, "UTN-FRC/Tests", PATH, "2026-10-01T10:00:00Z", "teacher");
            insertAssignment(conn, "other/repo", PATH, "2026-10-01T10:00:00Z", "teacher");
        }

        flyway(null).migrate();

        try (Connection conn = openConnection(); Statement stmt = conn.createStatement()) {
            assertThat(strings(stmt, "SELECT tests_repo FROM challenge_target_assignment ORDER BY tests_repo"))
                    .containsExactly("other/repo", "utn-frc/tests");
        }
    }

    @Test
    void whenTwoAssignmentsDifferOnlyByCaseTheMostRecentlyUpdatedSurvives() throws Exception {
        try (Connection conn = openConnection()) {
            insertAssignment(conn, "UTN-FRC/Tests", PATH, "2026-10-01T10:00:00Z", "teacher-old");
            insertAssignment(conn, "utn-frc/tests", PATH, "2026-10-02T10:00:00Z", "teacher-new");
            insertAssignment(conn, "Utn-Frc/TESTS", PATH, "2026-09-30T10:00:00Z", "teacher-oldest");
        }

        flyway(null).migrate();

        try (Connection conn = openConnection(); Statement stmt = conn.createStatement()) {
            assertThat(strings(stmt, "SELECT tests_repo || '|' || assigned_by FROM challenge_target_assignment"))
                    .containsExactly("utn-frc/tests|teacher-new");
        }
    }

    @Test
    void whenCollidingAssignmentsTieOnAssignedAtTheOutcomeIsDeterministic() throws Exception {
        try (Connection conn = openConnection()) {
            insertAssignment(conn, "UTN-FRC/Tests", PATH, "2026-10-01T10:00:00Z", "teacher-b");
            insertAssignment(conn, "utn-frc/tests", PATH, "2026-10-01T10:00:00Z", "teacher-a");
        }

        flyway(null).migrate();

        try (Connection conn = openConnection(); Statement stmt = conn.createStatement()) {
            // The tie breaks on the smallest original tests_repo ("UTN-FRC/Tests" < "utn-frc/tests").
            assertThat(strings(stmt, "SELECT assigned_by FROM challenge_target_assignment"))
                    .containsExactly("teacher-b");
        }
    }

    private static List<String> strings(final Statement stmt, final String sql) throws SQLException {
        final List<String> values = new ArrayList<>();
        try (ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                values.add(rs.getString(1));
            }
        }
        return values;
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

    private static void insertGradingJob(final Connection conn, final String executionId,
                                         final String attemptId, final String testsRepo) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO grading_job (
                    execution_id, attempt_id, profile_id,
                    source_repo, source_sha, tests_repo, tests_sha, tests_path, pipeline_target_id
                ) VALUES (?::uuid, ?, 'java21-junit', 'Student/Repo',
                    'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', ?,
                    'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb', ?, 1)
                """)) {
            ps.setString(1, executionId);
            ps.setString(2, attemptId);
            ps.setString(3, testsRepo);
            ps.setString(4, PATH);
            ps.executeUpdate();
        }
    }

    private static void insertAssignment(final Connection conn, final String testsRepo,
                                         final String testsPath, final String assignedAt,
                                         final String assignedBy) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO challenge_target_assignment (
                    tests_repo, tests_path, pipeline_target_id, assigned_by, assigned_at
                ) VALUES (?, ?, 1, ?, ?::timestamptz)
                """)) {
            ps.setString(1, testsRepo);
            ps.setString(2, testsPath);
            ps.setString(3, assignedBy);
            ps.setString(4, assignedAt);
            ps.executeUpdate();
        }
    }

    private static Connection openConnection() throws SQLException {
        return DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }
}
