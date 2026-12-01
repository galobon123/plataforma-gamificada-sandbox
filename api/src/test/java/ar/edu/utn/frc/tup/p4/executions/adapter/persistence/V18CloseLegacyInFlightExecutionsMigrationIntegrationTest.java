package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifica que la migracion V18 pase a INTERNAL_ERROR las ejecuciones en curso
 * del camino viejo (sin fila en grading_job) y conserve intactas las del camino nuevo.
 */
class V18CloseLegacyInFlightExecutionsMigrationIntegrationTest extends AbstractPostgresTest {

    @Test
    void migratesClosingLegacyInFlightExecutionsWhilePreservingSourceExecutions() {
        // 1. Migramos hasta V17 (estado previo a V18)
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .target(MigrationVersion.fromVersion("17"))
                .load()
                .migrate();

        final JdbcTemplate jdbcTemplate = jdbcTemplate();

        // 2. Insertamos casos de prueba:
        // Caso A: Ejecucion vieja en QUEUED sin grading_job (debe pasar a INTERNAL_ERROR)
        final UUID legacyQueued = insertExecution(jdbcTemplate, "QUEUED");

        // Caso B: Ejecucion vieja en RUNNING sin grading_job (debe pasar a INTERNAL_ERROR)
        final UUID legacyRunning = insertExecution(jdbcTemplate, "RUNNING");

        // Caso C: Ejecucion vieja terminal COMPLETED sin grading_job (no debe cambiar)
        final UUID legacyCompleted = insertExecution(jdbcTemplate, "COMPLETED");

        // Caso D: Ejecucion nueva en QUEUED con grading_job (no debe cambiar)
        final UUID sourceQueued = insertExecution(jdbcTemplate, "QUEUED");
        insertGradingJob(jdbcTemplate, sourceQueued, "PENDING");

        // Caso E: Ejecucion nueva en RUNNING con grading_job (no debe cambiar)
        final UUID sourceRunning = insertExecution(jdbcTemplate, "RUNNING");
        insertGradingJob(jdbcTemplate, sourceRunning, "RUNNING");

        // 3. Ejecutamos la migracion V18
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load()
                .migrate();

        // 4. Verificaciones
        assertThat(getStatus(jdbcTemplate, legacyQueued)).isEqualTo("INTERNAL_ERROR");
        assertThat(getStatus(jdbcTemplate, legacyRunning)).isEqualTo("INTERNAL_ERROR");
        assertThat(getStatus(jdbcTemplate, legacyCompleted)).isEqualTo("COMPLETED");
        assertThat(getStatus(jdbcTemplate, sourceQueued)).isEqualTo("QUEUED");
        assertThat(getStatus(jdbcTemplate, sourceRunning)).isEqualTo("RUNNING");
    }

    private JdbcTemplate jdbcTemplate() {
        final DriverManagerDataSource dataSource = new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        return new JdbcTemplate(dataSource);
    }

    private UUID insertExecution(final JdbcTemplate jdbcTemplate, final String status) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (id, profile_id, student_id, course_id, idempotency_key, status) "
                        + "VALUES (?, 'java21-junit', 'student-1', 'course-1', ?, ?)",
                executionId, "idem-" + executionId, status);
        return executionId;
    }

    private void insertGradingJob(final JdbcTemplate jdbcTemplate, final UUID executionId, final String state) {
        final String sha = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";
        jdbcTemplate.update(
                "INSERT INTO grading_job (execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state) "
                        + "VALUES (?, ?, 'owner/repo', ?, 'owner/tests', ?, 'ej1', 'java21-junit', ?)",
                executionId, "att-" + executionId, sha, sha, state);
    }

    private String getStatus(final JdbcTemplate jdbcTemplate, final UUID executionId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM executions WHERE id = ?", String.class, executionId);
    }
}
