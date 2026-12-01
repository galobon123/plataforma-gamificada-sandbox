package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * HU-12.2-T2: V43 adds {@code grading_job.evaluation_ref} and splits the unique
 * index of the real jobs. The previous state is pinned to V42, so the legacy
 * rows are the ones that existed before the column.
 */
class GradingJobEvaluationRefMigrationIntegrationTest extends AbstractPostgresTest {

    private static final String SHA = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    private static JdbcTemplate jdbc;

    private static UUID legacyJob;

    @BeforeAll
    static void migrateWithALegacyRow() {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .target(MigrationVersion.fromVersion("42"))
                .load()
                .migrate();
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        legacyJob = insertLegacyJob("att-legacy");

        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load()
                .migrate();
    }

    @Test
    void legacyRowsKeepANullEvaluationRef() {
        final String ref = jdbc.queryForObject(
                "SELECT evaluation_ref FROM grading_job WHERE execution_id = ?", String.class, legacyJob);
        assertThat(ref).isNull();
    }

    @Test
    void aSecondJobWithoutRefForTheSamePairIsRejected() {
        insertJob("att-null-ref", null, false);
        assertThatThrownBy(() -> insertJob("att-null-ref", null, false))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void theSamePairAcceptsDifferentRefsAndAJobWithoutRef() {
        assertThatCode(() -> {
            insertJob("att-refs", null, false);
            insertJob("att-refs", "pmd-1", false);
            insertJob("att-refs", "pmd-2", false);
        }).doesNotThrowAnyException();
    }

    @Test
    void theSamePairAndTheSameRefIsRejected() {
        insertJob("att-same-ref", "pmd-1", false);
        assertThatThrownBy(() -> insertJob("att-same-ref", "pmd-1", false))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void dryRunsStayOutOfBothIndexes() {
        assertThatCode(() -> {
            insertJob("att-dry", null, true);
            insertJob("att-dry", null, true);
        }).doesNotThrowAnyException();
    }

    /** Legacy row, valid before and after V43 (no evaluation_ref column involved). */
    private static UUID insertLegacyJob(final String attemptId) {
        final UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO grading_job (execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, pipeline_target_id) "
                        + "VALUES (?, ?, 'owner/repo', ?, 'owner/tests', ?, 'ej1', 'java21-junit', 1)",
                id, attemptId, SHA, SHA);
        return id;
    }

    private static UUID insertJob(final String attemptId, final String evaluationRef, final boolean dryRun) {
        final UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, pipeline_target_id, evaluation_ref, "
                        + "is_dry_run, draft_config, config_sha256) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/repo', ?, 'owner/tests', ?, 'ej1', 'java21-junit', 1, ?, ?, "
                        + "CASE WHEN ? THEN '{}' END, CASE WHEN ? THEN repeat('a', 64) END)",
                id, attemptId, SHA, SHA, evaluationRef, dryRun, dryRun, dryRun);
        return id;
    }
}
