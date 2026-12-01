package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifica la existencia y estructura de la migración V36 de cuarentena
 * persistente del outbox (Issue #397).
 */
class V36OutboxPersistentQuarantineMigrationTest {

    @Test
    void migrationV36ExistsAndHasExpectedSqlStatements() throws IOException {
        final String migrationPath = "/db/migration/V36__outbox_persistent_quarantine.sql";
        try (InputStream stream = getClass().getResourceAsStream(migrationPath)) {
            assertThat(stream)
                    .withFailMessage("Migration V36 file should exist at %s", migrationPath)
                    .isNotNull();

            final String content = new String(stream.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(content).contains("ALTER TABLE outbox_messages");
            assertThat(content).contains("attempts INTEGER NOT NULL DEFAULT 0");
            assertThat(content).contains("last_error TEXT NULL");
            assertThat(content).contains("quarantined_at TIMESTAMP WITH TIME ZONE NULL");
            assertThat(content).contains("DROP INDEX IF EXISTS idx_outbox_messages_pending");
            assertThat(content).contains("CREATE INDEX idx_outbox_messages_pending");
            assertThat(content).contains("WHERE published_at IS NULL AND status != 'QUARANTINED'");
            assertThat(content.toUpperCase()).doesNotContain("DROP TABLE");
        }
    }
}
