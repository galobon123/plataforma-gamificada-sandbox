package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU-9.2-T1: the dry-run migration keeps the real jobs that already exist.
 * The previous state is pinned to V20, so the test does not depend on the
 * versions reserved by other open PRs.
 */
class GradingJobDryRunMigrationIntegrationTest extends AbstractPostgresTest {

    private static final String SHA = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    @Test
    void migrationKeepsExistingRows() {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .target(MigrationVersion.fromVersion("20"))
                .load()
                .migrate();
        final JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        final UUID first = insertJob(jdbc);
        final UUID second = insertJob(jdbc);

        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load()
                .migrate();

        final List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT execution_id, is_dry_run, draft_config, config_sha256, requested_by "
                        + "FROM grading_job WHERE execution_id IN (?, ?)", first, second);
        assertThat(rows).hasSize(2);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.get("is_dry_run")).isEqualTo(false);
            assertThat(row.get("draft_config")).isNull();
            assertThat(row.get("config_sha256")).isNull();
            assertThat(row.get("requested_by")).isNull();
        });
    }

    private static UUID insertJob(final JdbcTemplate jdbc) {
        final UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO grading_job (execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id) "
                        + "VALUES (?, ?, 'owner/repo', ?, 'owner/tests', ?, 'ej1', 'java21-junit')",
                id, "att-" + id, SHA, SHA);
        return id;
    }
}
