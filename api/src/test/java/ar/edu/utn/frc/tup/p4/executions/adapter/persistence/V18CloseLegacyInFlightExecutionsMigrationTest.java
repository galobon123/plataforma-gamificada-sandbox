package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifica la existencia y estructura de la migracion V18 de cierre de ejecuciones viejas.
 */
class V18CloseLegacyInFlightExecutionsMigrationTest {

    @Test
    void migrationV18ExistsAndClosesLegacyInFlightExecutions() throws IOException {
        final String migrationPath = "/db/migration/V18__close_legacy_in_flight_executions.sql";
        try (InputStream stream = getClass().getResourceAsStream(migrationPath)) {
            assertThat(stream)
                    .withFailMessage("Migration V18 file should exist at %s", migrationPath)
                    .isNotNull();

            final String content = new String(stream.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(content).contains("INTERNAL_ERROR");
            assertThat(content).contains("grading_job");
            assertThat(content).contains("NOT EXISTS");
            assertThat(content.toUpperCase()).doesNotContain("DROP TABLE");
            assertThat(content.toUpperCase()).doesNotContain("DROP COLUMN");
        }
    }
}
