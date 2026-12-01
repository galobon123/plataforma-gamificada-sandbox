package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifica la existencia y estructura de la migracion V30 de actualizacion
 * de status del outbox.
 */
class V30UpdatePublishedOutboxMessagesStatusMigrationTest {

    @Test
    void migrationV30ExistsAndHasExpectedSqlStatements() throws IOException {
        final String migrationPath = "/db/migration/V30__update_published_outbox_messages_status.sql";
        try (InputStream stream = getClass().getResourceAsStream(migrationPath)) {
            assertThat(stream)
                    .withFailMessage("Migration V30 file should exist at %s", migrationPath)
                    .isNotNull();

            final String content = new String(stream.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(content).contains("UPDATE outbox_messages");
            assertThat(content).contains("SET status = 'PUBLISHED'");
            assertThat(content).contains("published_at IS NOT NULL");
            assertThat(content).contains("chk_outbox_messages_status");
            assertThat(content).contains("'PENDING'");
            assertThat(content).contains("'PUBLISHED'");
            assertThat(content).contains("'QUARANTINED'");
            assertThat(content).contains("DROP INDEX IF EXISTS uq_outbox_execution_completed_aggregate_type_status");
            assertThat(content).contains("CREATE UNIQUE INDEX IF NOT EXISTS uq_outbox_execution_completed_aggregate_type");
            assertThat(content).contains("DROP CONSTRAINT IF EXISTS chk_outbox_messages_status");
            assertThat(content).contains("ON outbox_messages (aggregate_id, type)");
            assertThat(content).contains("WHERE type = 'ExecutionCompleted'");
            assertThat(content.toUpperCase()).doesNotContain("DROP TABLE");
            assertThat(content.toUpperCase()).doesNotContain("DROP COLUMN");
        }
    }
}
