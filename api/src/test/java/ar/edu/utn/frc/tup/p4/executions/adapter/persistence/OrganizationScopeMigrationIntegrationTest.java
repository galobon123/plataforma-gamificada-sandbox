package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Verifies the V46-V49 organization scope migrations against rows written at the last pre-scope version. */
class OrganizationScopeMigrationIntegrationTest extends AbstractPostgresTest {
    private static final String TUP = "00000000-0000-4000-8000-000000000001";

    /** Last schema version before the organization scope migrations (V46). */
    private static final String LAST_UNSCOPED_VERSION = "45";

    @Test
    void backfillsLegacyRowsDropsDefaultsAndAddsScopedIndexesAndCorrelationColumns() {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .target(MigrationVersion.fromVersion(LAST_UNSCOPED_VERSION))
                .load()
                .migrate();
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));

        UUID executionId = UUID.randomUUID();
        UUID outboxId = UUID.randomUUID();
        jdbc.update("INSERT INTO executions (id, profile_id, student_id, course_id, idempotency_key, status) "
                + "VALUES (?, 'java21-junit', 'student-1', 'course-1', ?, 'QUEUED')",
                executionId, "legacy-" + executionId);
        Long targetId = jdbc.queryForObject("SELECT id FROM pipeline_target WHERE is_default", Long.class);
        jdbc.update("INSERT INTO grading_job (execution_id, attempt_id, source_repo, source_sha, tests_repo, "
                        + "tests_sha, tests_path, profile_id, pipeline_target_id) VALUES (?, ?, 'owner/source', ?, "
                        + "'owner/tests', ?, 'ej1', 'java21-junit', ?)",
                executionId, "attempt-" + executionId, "3f9a1c2e4b5d6f708192a3b4c5d6f708192a3b4c",
                "3f9a1c2e4b5d6f708192a3b4c5d6f708192a3b4c", targetId);
        jdbc.update("INSERT INTO outbox_messages (id, aggregate_id, aggregate_type, type, payload) "
                + "VALUES (?, ?, 'Execution', 'ExecutionCompleted', CAST('{}' AS jsonb))", outboxId, executionId);
        jdbc.update("INSERT INTO challenge_target_assignment (tests_repo, tests_path, pipeline_target_id) "
                + "VALUES ('owner/tests', 'ej1/grading.yml', ?)", targetId);

        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load()
                .migrate();

        assertThat(jdbc.queryForObject("SELECT organization_id::text FROM executions WHERE id = ?", String.class,
                executionId)).isEqualTo(TUP);
        assertThat(jdbc.queryForObject("SELECT organization_id::text FROM grading_job WHERE execution_id = ?",
                String.class, executionId)).isEqualTo(TUP);
        assertThat(jdbc.queryForObject("SELECT pipeline_target_id FROM grading_job WHERE execution_id = ?",
                Long.class, executionId)).isEqualTo(targetId);
        assertThat(jdbc.queryForObject("SELECT organization_id::text FROM outbox_messages WHERE id = ?",
                String.class, outboxId)).isEqualTo(TUP);
        assertThat(jdbc.queryForObject("SELECT organization_id::text FROM challenge_target_assignment "
                + "WHERE tests_repo = 'owner/tests' AND tests_path = 'ej1/grading.yml'", String.class))
                .isEqualTo(TUP);
        assertThat(jdbc.queryForObject("SELECT status FROM organization_status WHERE organization_id = ?::uuid",
                String.class, TUP)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_indexes WHERE indexname IN "
                + "('uq_executions_organization_idempotency_key', 'uq_grading_job_source_pair')", Integer.class))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_name IN "
                + "('executions', 'outbox_messages') AND column_name IN ('traceparent', 'request_id')",
                Integer.class)).isEqualTo(4);

        assertOrganizationColumnHasNoDefault(jdbc, "executions");
        assertOrganizationColumnHasNoDefault(jdbc, "grading_job");
        assertOrganizationColumnHasNoDefault(jdbc, "outbox_messages");
        assertOrganizationColumnHasNoDefault(jdbc, "challenge_target_assignment");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO executions (id, profile_id, student_id, course_id, "
                + "idempotency_key, status) VALUES (?, 'java21-junit', 'student-1', 'course-1', ?, 'QUEUED')",
                UUID.randomUUID(), "missing-org-key")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO grading_job (execution_id, attempt_id, source_repo, "
                + "source_sha, tests_repo, tests_sha, tests_path, profile_id, pipeline_target_id) "
                + "VALUES (?, 'attempt-missing-org', 'owner/source', ?, 'owner/tests', ?, 'ej1', 'java21-junit', ?)",
                executionId, "3f9a1c2e4b5d6f708192a3b4c5d6f708192a3b4c",
                "3f9a1c2e4b5d6f708192a3b4c5d6f708192a3b4c", targetId))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO outbox_messages (id, aggregate_id, aggregate_type, type, "
                + "payload) VALUES (?, ?, 'Execution', 'ExecutionCompleted', CAST('{}' AS jsonb))",
                UUID.randomUUID(), executionId)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO challenge_target_assignment "
                + "(tests_repo, tests_path, pipeline_target_id) VALUES ('owner/other', 'ej2/grading.yml', ?)",
                targetId)).isInstanceOf(DataIntegrityViolationException.class);
    }

    private static void assertOrganizationColumnHasNoDefault(final JdbcTemplate jdbc, final String tableName) {
        assertThat(jdbc.queryForObject("SELECT column_default FROM information_schema.columns "
                + "WHERE table_schema = current_schema() AND table_name = ? AND column_name = 'organization_id'",
                String.class, tableName)).isNull();
    }
}
