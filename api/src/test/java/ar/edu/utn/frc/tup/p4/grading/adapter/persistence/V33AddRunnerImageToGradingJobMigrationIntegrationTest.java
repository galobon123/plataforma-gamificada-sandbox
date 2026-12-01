package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pruebas de integración para {@code V33__add_runner_image_to_grading_job.sql} (Issue #396).
 * Verifica la creación de la columna runner_image, la conservación de filas históricas en null,
 * y la persistencia de imágenes en filas nuevas.
 */
class V33AddRunnerImageToGradingJobMigrationIntegrationTest extends AbstractPostgresTest {

    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String DIGEST =
            "ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:"
                    + "ebc3624fd58a40d7fb4a5d7b3f41eedd8cf4017e11ea2a5ec959efda2f93442d";

    @BeforeEach
    void migrateClean() {
        flyway(null).clean();
        flyway(null).migrate();
    }

    @Test
    void upgradesToV33AndLeavesHistoricalJobsWithNullRunnerImage() throws Exception {
        migrateToV32();

        try (Connection conn = openConnection()) {
            insertJobAtV32(conn, "11111111-1111-1111-1111-111111111111", "attempt-1");
        }

        final Flyway flywayToLatest = flyway(null);
        flywayToLatest.migrate();
        assertThat(flywayToLatest.info().current().getVersion().getVersion())
                .isGreaterThanOrEqualTo("33");

        try (Connection conn = openConnection(); Statement stmt = conn.createStatement()) {
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT runner_image FROM grading_job WHERE attempt_id = 'attempt-1'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("runner_image")).isNull();
            }

            stmt.executeUpdate("UPDATE grading_job SET runner_image = '" + DIGEST
                    + "' WHERE attempt_id = 'attempt-1'");

            try (ResultSet rs = stmt.executeQuery(
                    "SELECT runner_image FROM grading_job WHERE attempt_id = 'attempt-1'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("runner_image")).isEqualTo(DIGEST);
            }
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

    private static void migrateToV32() {
        flyway(null).clean();
        flyway(MigrationVersion.fromVersion("32")).migrate();
    }

    private static Connection openConnection() throws SQLException {
        return DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    private static void insertJobAtV32(final Connection conn,
                                       final String executionId,
                                       final String attemptId) throws SQLException {
        final String sql = "INSERT INTO grading_job ("
                + "execution_id, attempt_id, source_repo, source_sha, tests_repo, tests_sha, "
                + "tests_path, profile_id, state, pipeline_target_id"
                + ") VALUES (?::uuid, ?, 'owner/app', ?, 'owner/tests', ?, 'tests/ej1', 'java21-junit', 'PENDING', 1)";
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, executionId);
            stmt.setString(2, attemptId);
            stmt.setString(3, SHA);
            stmt.setString(4, SHA);
            stmt.executeUpdate();
        }
    }
}
