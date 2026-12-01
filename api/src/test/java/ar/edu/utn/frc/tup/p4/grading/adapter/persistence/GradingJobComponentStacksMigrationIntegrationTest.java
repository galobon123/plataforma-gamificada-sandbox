package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * V52 adds the nullable {@code grading_job.component_stacks}: it applies on an empty database, has no default, and
 * leaves the rows that existed before it with NULL.
 */
class GradingJobComponentStacksMigrationIntegrationTest extends AbstractPostgresTest {

    private static final String SHA = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    private static JdbcTemplate jdbc;

    private static UUID legacyJob;

    @BeforeAll
    static void migrateWithALegacyRow() {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .target(MigrationVersion.fromVersion("51"))
                .load()
                .migrate();
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        legacyJob = insertJob(false);

        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load()
                .migrate();
    }

    @Test
    void theColumnIsANullableJsonbWithoutDefault() {
        final List<Map<String, Object>> columns = jdbc.queryForList(
                "SELECT data_type, is_nullable, column_default FROM information_schema.columns "
                        + "WHERE table_name = 'grading_job' AND column_name = 'component_stacks'");

        assertThat(columns).hasSize(1);
        assertThat(columns.get(0)).containsEntry("data_type", "jsonb").containsEntry("is_nullable", "YES")
                .containsEntry("column_default", null);
    }

    @Test
    void rowsThatExistedBeforeKeepNull() {
        final Boolean isNull = jdbc.queryForObject(
                "SELECT component_stacks IS NULL FROM grading_job WHERE execution_id = ?", Boolean.class, legacyJob);

        assertThat(isNull).isTrue();
    }

    @Test
    void aNewRowWithoutStacksIsNullAndOneWithStacksKeepsThem() {
        final UUID plain = insertJob(false);
        final UUID withStacks = insertJob(true);

        assertThat(jdbc.queryForObject("SELECT component_stacks IS NULL FROM grading_job WHERE execution_id = ?",
                Boolean.class, plain)).isTrue();
        assertThat(jdbc.queryForObject("SELECT component_stacks ->> 'api' FROM grading_job WHERE execution_id = ?",
                String.class, withStacks)).isEqualTo("aspnet-core");
    }

    private static UUID insertJob(final boolean stacks) {
        final UUID id = UUID.randomUUID();
        final boolean hasColumn = Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM "
                + "information_schema.columns WHERE table_name = 'grading_job' AND column_name = 'component_stacks')",
                Boolean.class));
        jdbc.update("INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, pipeline_target_id"
                        + (stacks && hasColumn ? ", component_stacks" : "") + ") "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/repo', ?, 'owner/tests', "
                        + "?, 'ej1', 'dotnet10-mstest', 1" + (stacks && hasColumn ? ", '{\"api\": \"aspnet-core\"}'" : "")
                        + ")", id, id.toString(), SHA, SHA);
        return id;
    }
}
