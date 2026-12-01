package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration tests for {@code V27__add_pipeline_target_to_grading_job.sql}
 * (HU-10.2-T1).
 */
class V27PipelineTargetOnGradingJobMigrationIntegrationTest extends AbstractPostgresTest {

    @BeforeEach
    void migrateClean() {
        flyway(null).clean();
        flyway(null).migrate();
    }

    @Test
    void upgradesFromV26BackfillingEveryJobWithTheDefaultTarget() throws Exception {
        migrateToV26();

        final long defaultTargetId;
        try (Connection conn = openConnection(); Statement stmt = conn.createStatement()) {
            defaultTargetId = findDefaultTargetId(stmt);
            insertGradingJob(conn, "11111111-1111-1111-1111-111111111111",
                    "attempt-dispatched", "DISPATCHED", "GITHUB_ACTIONS");
            insertGradingJob(conn, "22222222-2222-2222-2222-222222222222",
                    "attempt-pending", "PENDING", null);
            insertGradingJob(conn, "33333333-3333-3333-3333-333333333333",
                    "attempt-jenkins", "RUNNING", "JENKINS");
        }

        final Flyway flywayToLatest = flyway(null);
        flywayToLatest.migrate();
        assertThat(flywayToLatest.info().current().getVersion().getVersion())
                .isGreaterThanOrEqualTo("27");

        try (Connection conn = openConnection(); Statement stmt = conn.createStatement()) {
            // The backfill points every pre-existing row at the seed target V25 left
            // as the default one: the single GITHUB_ACTIONS destination.
            assertTheBackfilledTargetIsTheActionsDefault(stmt, defaultTargetId);
            assertThat(pipelineTargetIdOf(stmt, "attempt-dispatched")).isEqualTo(defaultTargetId);
            // The task text mentioned leaving the PENDING and JENKINS rows in NULL, but
            // the agreed V27 makes the column NOT NULL (the job is born with its target
            // at INSERT time), so the backfill covers every row. See the Taiga comment
            // on HU-10.2-T1 about this divergence.
            assertThat(pipelineTargetIdOf(stmt, "attempt-pending")).isEqualTo(defaultTargetId);
            assertThat(pipelineTargetIdOf(stmt, "attempt-jenkins")).isEqualTo(defaultTargetId);

            // The backfill only writes pipeline_target_id, never dispatch data.
            assertThat(executorKindOf(stmt, "attempt-dispatched")).isEqualTo("GITHUB_ACTIONS");
            assertThat(executorKindOf(stmt, "attempt-pending")).isNull();
            assertThat(executorKindOf(stmt, "attempt-jenkins")).isEqualTo("JENKINS");

            assertThat(findIndexDef(conn, "grading_job", "idx_grading_job_pipeline_target"))
                    .isNotNull()
                    .contains("(pipeline_target_id)");
        }
    }

    @Test
    void rejectsAJobWithoutTargetAfterTheMigration() throws Exception {
        try (Connection conn = openConnection(); Statement stmt = conn.createStatement()) {
            assertThatThrownBy(() -> stmt.executeUpdate("""
                    INSERT INTO grading_job (organization_id,
                        execution_id, attempt_id, profile_id,
                        source_repo, source_sha, tests_repo, tests_sha, tests_path, state
                    ) VALUES ('11111111-1111-4111-8111-111111111111',
                        '55555555-5555-5555-5555-555555555555', 'attempt-without-target',
                        'java21-junit', 'utn-tpi/sub-1',
                        'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
                        'utn-tpi/tests',
                        'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb',
                        'tp1/grading.yml', 'PENDING'
                    )
                    """))
                    .isInstanceOf(PSQLException.class)
                    .satisfies(ex -> assertThat(((PSQLException) ex).getSQLState())
                            .isEqualTo("23502"));
        }
    }

    @Test
    void foreignKeyRejectsAnUnknownTarget() throws Exception {
        try (Connection conn = openConnection(); Statement stmt = conn.createStatement()) {
            assertThatThrownBy(() -> stmt.executeUpdate("""
                    INSERT INTO grading_job (organization_id,
                        execution_id, attempt_id, profile_id,
                        source_repo, source_sha, tests_repo, tests_sha, tests_path,
                        state, pipeline_target_id
                    ) VALUES ('11111111-1111-4111-8111-111111111111',
                        '66666666-6666-6666-6666-666666666666', 'attempt-unknown-target',
                        'java21-junit', 'utn-tpi/sub-1',
                        'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
                        'utn-tpi/tests',
                        'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb',
                        'tp1/grading.yml', 'PENDING', 999999
                    )
                    """))
                    .isInstanceOf(PSQLException.class)
                    .satisfies(ex -> assertThat(((PSQLException) ex).getSQLState())
                            .isEqualTo("23503"));
        }
    }

    @Test
    void deletingABackfilledTargetFails() throws Exception {
        migrateToV26();

        final long defaultTargetId;
        try (Connection conn = openConnection(); Statement stmt = conn.createStatement()) {
            defaultTargetId = findDefaultTargetId(stmt);
            insertGradingJob(conn, "77777777-7777-7777-7777-777777777777",
                    "attempt-backfilled", "DISPATCHED", "GITHUB_ACTIONS");
        }

        flyway(null).migrate();

        try (Connection conn = openConnection(); Statement stmt = conn.createStatement()) {
            assertTheBackfilledTargetIsTheActionsDefault(stmt, defaultTargetId);
            assertThat(pipelineTargetIdOf(stmt, "attempt-backfilled")).isEqualTo(defaultTargetId);
            assertThatThrownBy(() -> stmt.executeUpdate(
                    "DELETE FROM pipeline_target WHERE id = " + defaultTargetId))
                    .isInstanceOf(PSQLException.class)
                    .satisfies(ex -> assertThat(((PSQLException) ex).getSQLState())
                            .isEqualTo("23503"));
        }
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

    private static void migrateToV26() {
        flyway(null).clean();
        flyway(MigrationVersion.fromVersion("26")).migrate();
    }

    private static void insertGradingJob(
            final Connection conn,
            final String executionId,
            final String attemptId,
            final String state,
            final String executorKind) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO grading_job (
                    execution_id, attempt_id, profile_id,
                    source_repo, source_sha, tests_repo, tests_sha, tests_path,
                    state, executor_kind
                ) VALUES (?::uuid, ?, 'java21-junit', 'utn-tpi/sub-1',
                    'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
                    'utn-tpi/tests',
                    'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb',
                    'tp1/grading.yml', ?, ?)
                """)) {
            ps.setString(1, executionId);
            ps.setString(2, attemptId);
            ps.setString(3, state);
            ps.setString(4, executorKind);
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

    private static long findDefaultTargetId(final Statement stmt) throws SQLException {
        try (ResultSet rs = stmt.executeQuery(
                "SELECT id FROM pipeline_target WHERE is_default = TRUE")) {
            assertThat(rs.next()).isTrue();
            return rs.getLong("id");
        }
    }

    private static void assertTheBackfilledTargetIsTheActionsDefault(
            final Statement stmt, final long targetId) throws SQLException {
        try (ResultSet rs = stmt.executeQuery(
                "SELECT name, kind, is_default FROM pipeline_target WHERE id = " + targetId)) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString("kind")).isEqualTo("GITHUB_ACTIONS");
            assertThat(rs.getString("name")).isEqualTo("GitHub Actions (default)");
            assertThat(rs.getBoolean("is_default")).isTrue();
        }
    }

    private static String findIndexDef(
            final Connection conn, final String tableName, final String indexName)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT indexdef
                FROM pg_indexes
                WHERE schemaname = 'public'
                  AND tablename = ?
                  AND indexname = ?
                """)) {
            ps.setString(1, tableName);
            ps.setString(2, indexName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString("indexdef") : null;
            }
        }
    }

    private static Connection openConnection() throws SQLException {
        return DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }
}
