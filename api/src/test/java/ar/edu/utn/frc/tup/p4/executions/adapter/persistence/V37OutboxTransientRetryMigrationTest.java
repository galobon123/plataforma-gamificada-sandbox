package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifica la migración V37 con las columnas de reintento transitorio del
 * outbox (issue #563).
 */
class V37OutboxTransientRetryMigrationTest {

    @Test
    void migrationV37ExistsAndAddsTheRetryColumns() throws IOException {
        final String migrationPath = "/db/migration/V37__outbox_transient_retry.sql";
        try (InputStream stream = getClass().getResourceAsStream(migrationPath)) {
            assertThat(stream)
                    .withFailMessage("Migration V37 file should exist at %s", migrationPath)
                    .isNotNull();

            final String content = new String(stream.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(content).contains("ALTER TABLE outbox_messages");
            assertThat(content).contains("next_retry_at TIMESTAMP WITH TIME ZONE NULL");
            assertThat(content).contains("transient_failures INTEGER NOT NULL DEFAULT 0");
            assertThat(content.toUpperCase()).doesNotContain("DROP TABLE");
        }
    }
}
