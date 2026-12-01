package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifica la existencia y estructura de la migración V16 de retiro de sandbox_worker.
 */
class V16RetireSandboxWorkerRoleMigrationTest {

    private static final List<String> EXISTING_MIGRATIONS = List.of(
            "/db/migration/V1__create_executions_table.sql",
            "/db/migration/V2__create_outbox_table.sql",
            "/db/migration/V3__add_execution_status_check_constraint.sql",
            "/db/migration/V4__add_published_at_to_outbox.sql",
            "/db/migration/V5__create_execution_files_table.sql",
            "/db/migration/V6__create_sandbox_worker_role.sql",
            "/db/migration/V7__add_student_status_index_to_executions.sql",
            "/db/migration/V8__grant_outbox_insert_to_worker.sql",
            "/db/migration/V9__add_request_fingerprint_to_executions.sql",
            "/db/migration/V10__grant_execution_files_read_to_worker.sql",
            "/db/migration/V11__add_unique_constraint_to_outbox_messages.sql",
            "/db/migration/V12__executions_updated_at_not_null.sql",
            "/db/migration/V13__create_grading_job_table.sql",
            "/db/migration/V14__create_github_dispatches_table.sql"
    );

    @Test
    void migrationV16ExistsAndIsGuardedWithoutDroppingTablesOrColumns() throws IOException {
        String migrationPath = "/db/migration/V16__retire_sandbox_worker_role.sql";
        try (InputStream stream = getClass().getResourceAsStream(migrationPath)) {
            assertThat(stream)
                    .withFailMessage("Migration V16 file should exist at %s", migrationPath)
                    .isNotNull();

            String content = new String(stream.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(content).contains("IF EXISTS");
            assertThat(content).contains("NOLOGIN");
            assertThat(content.toUpperCase()).doesNotContain("DROP TABLE");
            assertThat(content.toUpperCase()).doesNotContain("DROP COLUMN");
        }
    }

    @Test
    void migrationsV1ToV14Exist() {
        for (String migrationPath : EXISTING_MIGRATIONS) {
            try (InputStream stream = getClass().getResourceAsStream(migrationPath)) {
                assertThat(stream)
                        .withFailMessage("Existing migration should exist at %s", migrationPath)
                        .isNotNull();
            } catch (IOException e) {
                throw new AssertionError("Failed to read migration resource: " + migrationPath, e);
            }
        }
    }
}
