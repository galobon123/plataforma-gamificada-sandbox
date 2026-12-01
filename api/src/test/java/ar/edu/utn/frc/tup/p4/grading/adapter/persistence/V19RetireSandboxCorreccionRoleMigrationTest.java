package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #220: V19 retires the sandbox_correccion role without touching tables,
 * and V13 (which created the role) stays in place. Runs without Docker.
 */
class V19RetireSandboxCorreccionRoleMigrationTest {

    private static final String V19 = "/db/migration/V19__retire_sandbox_correccion_role.sql";
    private static final String V13 = "/db/migration/V13__create_grading_job_table.sql";

    @Test
    void migrationExistsIsGuardedAndOnlyRetiresTheRole() throws IOException {
        try (InputStream stream = getClass().getResourceAsStream(V19)) {
            assertThat(stream).withFailMessage("Migration V19 should exist at %s", V19).isNotNull();
            final String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8).toUpperCase(Locale.ROOT);

            assertThat(sql).contains("IF EXISTS", "SANDBOX_CORRECCION", "NOLOGIN");
            assertThat(sql).doesNotContain("DROP TABLE", "DROP COLUMN");
        }
    }

    @Test
    void v13IsStillThere() {
        assertThat(getClass().getResource(V13)).isNotNull();
    }
}
