package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration tests for {@code V26__create_challenge_target_assignment.sql}
 * (HU-10.3-T1).
 */
class V26ChallengeTargetAssignmentMigrationIntegrationTest extends AbstractPostgresTest {

    @BeforeEach
    void migrateCleanUpToV26() {
        final Flyway flyway = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .cleanDisabled(false)
                .load();
        flyway.clean();
        flyway.migrate();
    }

    @Test
    void upgradesFromV25WithExistingGradingJobsAndPipelineTargets() throws Exception {
        final Flyway flywayToV25 = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("25"))
                .cleanDisabled(false)
                .load();
        flywayToV25.clean();
        flywayToV25.migrate();

        try (Connection conn = openConnection();
             Statement stmt = conn.createStatement()) {
            stmt.executeUpdate("""
                    INSERT INTO grading_job (
                        execution_id, attempt_id, profile_id,
                        source_repo, source_sha, tests_repo, tests_sha, tests_path,
                        is_dry_run
                    ) VALUES (
                        '11111111-1111-1111-1111-111111111111', 'attempt-1',
                        'java21-junit', 'utn-tpi/sub-1',
                        'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
                        'utn-tpi/tests',
                        'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb',
                        'tp1/grading.yml',
                        FALSE
                    )
                    """);
        }

        final Flyway flywayToLatest = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .load();
        flywayToLatest.migrate();

        assertThat(flywayToLatest.info().current().getVersion().getVersion())
                .isGreaterThanOrEqualTo("26");
    }

    @Test
    void primaryKeyRejectsTheSameTupleTwice() throws Exception {
        try (Connection conn = openConnection();
             Statement stmt = conn.createStatement()) {
            final long defaultId = findDefaultTargetId(stmt);

            stmt.executeUpdate("""
                    INSERT INTO challenge_target_assignment (organization_id,
                        tests_repo, tests_path, pipeline_target_id, assigned_by
                    ) VALUES ('11111111-1111-4111-8111-111111111111',
                        'utn-tpi/tests', 'tp1/grading.yml', %d, 'teacher-1'
                    )
                    """.formatted(defaultId));

            try (ResultSet rs = stmt.executeQuery("""
                    SELECT assigned_at
                    FROM challenge_target_assignment
                    WHERE tests_repo = 'utn-tpi/tests' AND tests_path = 'tp1/grading.yml'
                    """)) {
                assertThat(rs.next()).isTrue();
                final Timestamp assignedAt = rs.getTimestamp("assigned_at");
                assertThat(assignedAt).isNotNull();
            }

            assertThatThrownBy(() -> stmt.executeUpdate("""
                    INSERT INTO challenge_target_assignment (organization_id,
                        tests_repo, tests_path, pipeline_target_id, assigned_by
                    ) VALUES ('11111111-1111-4111-8111-111111111111',
                        'utn-tpi/tests', 'tp1/grading.yml', %d, 'teacher-1'
                    )
                    """.formatted(defaultId)))
                    .isInstanceOf(PSQLException.class)
                    .satisfies(ex -> assertThat(((PSQLException) ex).getSQLState()).isEqualTo("23505"));
        }
    }

    @Test
    void foreignKeyRejectsAnUnknownTarget() throws Exception {
        try (Connection conn = openConnection();
             Statement stmt = conn.createStatement()) {
            assertThatThrownBy(() -> stmt.executeUpdate("""
                    INSERT INTO challenge_target_assignment (organization_id,
                        tests_repo, tests_path, pipeline_target_id, assigned_by
                    ) VALUES ('11111111-1111-4111-8111-111111111111',
                        'utn-tpi/tests', 'tp1/grading.yml', 999999, 'teacher-1'
                    )
                    """))
                    .isInstanceOf(PSQLException.class)
                    .satisfies(ex -> assertThat(((PSQLException) ex).getSQLState()).isEqualTo("23503"));
        }
    }

    @Test
    void deletingAnAssignedTargetFails() throws Exception {
        try (Connection conn = openConnection();
             Statement stmt = conn.createStatement()) {
            final long customTargetId;
            try (ResultSet rs = stmt.executeQuery("""
                    INSERT INTO pipeline_target (
                        name, kind, repo, workflow, credential_ref, is_default, active
                    ) VALUES (
                        'Dedicated target', 'GITHUB_ACTIONS', 'org/repo-2', 'grade.yml',
                        'env:GITHUB_ACTIONS_DEDICATED', FALSE, TRUE
                    ) RETURNING id
                    """)) {
                assertThat(rs.next()).isTrue();
                customTargetId = rs.getLong(1);
            }

            stmt.executeUpdate("""
                    INSERT INTO challenge_target_assignment (organization_id,
                        tests_repo, tests_path, pipeline_target_id, assigned_by
                    ) VALUES ('11111111-1111-4111-8111-111111111111',
                        'utn-tpi/tests', 'tp1/grading.yml', %d, 'teacher-1'
                    )
                    """.formatted(customTargetId));

            assertThatThrownBy(() -> stmt.executeUpdate(
                    "DELETE FROM pipeline_target WHERE id = " + customTargetId))
                    .isInstanceOf(PSQLException.class)
                    .satisfies(ex -> assertThat(((PSQLException) ex).getSQLState()).isEqualTo("23503"));
        }
    }

    @Test
    void indexOnGradingJobTestsScopeExists() throws Exception {
        try (Connection conn = openConnection()) {
            final String gradingJobIndexDef = findIndexDef(
                    conn, "grading_job", "idx_grading_job_challenge");
            assertThat(gradingJobIndexDef)
                    .isNotNull()
                    .contains("(tests_repo, tests_path, is_dry_run, created_at)");

            final String assignmentTargetIndexDef = findIndexDef(
                    conn,
                    "challenge_target_assignment",
                    "idx_challenge_target_assignment_target");
            assertThat(assignmentTargetIndexDef)
                    .isNotNull()
                    .contains("(pipeline_target_id)");
        }
    }

    @Test
    void entityIdAndPrePersistPopulateDefaults() {
        final ChallengeTargetAssignmentEntity.ChallengeTargetAssignmentId id1 =
                new ChallengeTargetAssignmentEntity.ChallengeTargetAssignmentId(
                TestOrganizationIds.ORGANIZATION_ID,
                "utn-tpi/tests",
                "tp1/grading.yml"
        );
        final ChallengeTargetAssignmentEntity.ChallengeTargetAssignmentId id2 =
                new ChallengeTargetAssignmentEntity.ChallengeTargetAssignmentId(
                TestOrganizationIds.ORGANIZATION_ID,
                "utn-tpi/tests",
                "tp1/grading.yml"
        );
        assertThat(id1).isEqualTo(id2).hasSameHashCodeAs(id2);

        final ChallengeTargetAssignmentEntity entity = ChallengeTargetAssignmentEntity.builder()
                .id(id1)
                .pipelineTargetId(1L)
                .assignedBy("teacher-1")
                .build();
        entity.onCreate();

        assertThat(entity.getId()).isEqualTo(id1);
        assertThat(entity.getPipelineTargetId()).isEqualTo(1L);
        assertThat(entity.getAssignedBy()).isEqualTo("teacher-1");
        assertThat(entity.getAssignedAt()).isNotNull();
    }

    private static long findDefaultTargetId(final Statement stmt) throws SQLException {
        try (ResultSet rs = stmt.executeQuery(
                "SELECT id FROM pipeline_target WHERE is_default = TRUE")) {
            assertThat(rs.next()).isTrue();
            return rs.getLong("id");
        }
    }

    private static String findIndexDef(
            final Connection conn,
            final String tableName,
            final String indexName) throws SQLException {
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
