package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifica que V11 aplique la idempotencia únicamente a ExecutionCompleted.
 */
class OutboxV11MigrationIntegrationTest extends AbstractPostgresTest {

    @Test
    void migratesWithHistoricalWorkRequestedDuplicatesAndRejectsExecutionCompletedDuplicates() {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .target(MigrationVersion.fromVersion("10"))
                .load()
                .migrate();
        JdbcTemplate jdbcTemplate = jdbcTemplate();
        UUID executionId = insertExecution(jdbcTemplate);

        insertOutbox(jdbcTemplate, executionId, "WorkRequested");
        insertOutbox(jdbcTemplate, executionId, "WorkRequested");

        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load()
                .migrate();

        Integer workRequestedRows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox_messages WHERE aggregate_id = ? AND type = 'WorkRequested'",
                Integer.class, executionId);
        assertThat(workRequestedRows).isEqualTo(2);

        insertScopedOutbox(jdbcTemplate, executionId, "ExecutionCompleted");
        assertThatThrownBy(() -> insertScopedOutbox(jdbcTemplate, executionId, "ExecutionCompleted"))
                .isInstanceOf(DuplicateKeyException.class);
    }

    private JdbcTemplate jdbcTemplate() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        return new JdbcTemplate(dataSource);
    }

    private UUID insertExecution(final JdbcTemplate jdbcTemplate) {
        UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (id, profile_id, student_id, course_id, idempotency_key, status) "
                        + "VALUES (?, 'java21-junit', 'student-1', 'course-1', ?, 'RUNNING')",
                executionId, "idem-" + executionId);
        return executionId;
    }

    private void insertScopedOutbox(final JdbcTemplate jdbcTemplate, final UUID executionId, final String type) {
        jdbcTemplate.update(
                "INSERT INTO outbox_messages "
                        + "(id, aggregate_id, aggregate_type, type, payload, status, organization_id) "
                        + "VALUES (?, ?, 'Execution', ?, '{}'::jsonb, 'PENDING', ?::uuid)",
                UUID.randomUUID(), executionId, type, "11111111-1111-4111-8111-111111111111");
    }

    private void insertOutbox(final JdbcTemplate jdbcTemplate, final UUID executionId, final String type) {
        jdbcTemplate.update(
                "INSERT INTO outbox_messages "
                        + "(id, aggregate_id, aggregate_type, type, payload, status) "
                        + "VALUES (?, ?, 'Execution', ?, '{}'::jsonb, 'PENDING')",
                UUID.randomUUID(), executionId, type);
    }
}
