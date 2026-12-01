package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * HU-9.2-T1 against real PostgreSQL: the dry-run columns of {@code grading_job}
 * (default, CHECK, partial unique index and the challenge index), applied by
 * Flyway up to the latest version.
 */
class GradingJobDryRunSchemaIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    private static final String SHA256 = "a".repeat(64);

    private static JdbcTemplate jdbc;

    @BeforeAll
    static void init() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
    }

    @Test
    void existingRowsDefaultToNotDryRun() {
        final UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/repo', ?, 'owner/tests-default', ?, 'ej1', "
                        + "'java21-junit', 1)",
                id, "att-" + id, SHA, SHA);

        final Boolean dryRun = jdbc.queryForObject(
                "SELECT is_dry_run FROM grading_job WHERE execution_id = ?", Boolean.class, id);

        assertThat(dryRun).isFalse();
    }

    @Test
    void twoDryRunsWithTheSameSourceShaAreAccepted() {
        final String attempt = "att-" + UUID.randomUUID();

        insertJob(UUID.randomUUID(), attempt, "owner/tests-twin", "ej1", true, "{}", SHA256);
        insertJob(UUID.randomUUID(), attempt, "owner/tests-twin", "ej1", true, "{}", SHA256);

        final Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM grading_job WHERE attempt_id = ?", Integer.class, attempt);
        assertThat(count).isEqualTo(2);
    }

    @Test
    void aRealPairStillRejectsADuplicate() {
        final String attempt = "att-" + UUID.randomUUID();
        insertJob(UUID.randomUUID(), attempt, "owner/tests-real", "ej1", false, null, null);

        assertThatThrownBy(() -> insertJob(UUID.randomUUID(), attempt, "owner/tests-real", "ej1",
                false, null, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_grading_job_source_pair");
    }

    @Test
    void aDryRunWithoutDraftConfigIsRejectedByTheCheck() {
        assertThatThrownBy(() -> insertJob(UUID.randomUUID(), "att-" + UUID.randomUUID(),
                "owner/tests-check", "ej1", true, null, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_grading_job_dry_run_columns");
    }

    @Test
    void aRealJobWithDraftConfigIsRejectedByTheCheck() {
        assertThatThrownBy(() -> insertJob(UUID.randomUUID(), "att-" + UUID.randomUUID(),
                "owner/tests-check", "ej1", false, "{}", SHA256))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_grading_job_dry_run_columns");
    }

    @Test
    void theChallengeIndexServesTheRealJobCount() {
        final String repo = "owner/tests-challenge";
        final String path = "ej-challenge";
        final String exists = "SELECT EXISTS (SELECT 1 FROM grading_job "
                + "WHERE tests_repo = '" + repo + "' AND tests_path = '" + path + "' AND is_dry_run = false)";

        insertJob(UUID.randomUUID(), "att-" + UUID.randomUUID(), repo, path, true, "{}", SHA256);
        assertThat(jdbc.queryForObject(exists, Boolean.class)).isFalse();

        insertJob(UUID.randomUUID(), "att-" + UUID.randomUUID(), repo, path, false, null, null);
        assertThat(jdbc.queryForObject(exists, Boolean.class)).isTrue();

        // With a handful of rows the planner prefers a sequential scan, so it is
        // switched off for this session: the point is that the index CAN serve the
        // predicate, not that the planner picks it on a tiny table.
        final String plan = explainWithoutSeqScan(exists);
        assertThat(plan).contains("idx_grading_job_challenge");
    }

    private static void insertJob(final UUID executionId, final String attemptId, final String testsRepo,
                                  final String testsPath, final boolean dryRun,
                                  final String draftConfig, final String configSha256) {
        jdbc.update("INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, is_dry_run, "
                        + "draft_config, config_sha256, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/repo', ?, ?, ?, ?, 'java21-junit', ?, ?, ?, 1)",
                executionId, attemptId, SHA, testsRepo, SHA, testsPath, dryRun, draftConfig, configSha256);
    }

    private static String explainWithoutSeqScan(final String query) {
        return jdbc.execute((java.sql.Connection con) -> {
            try (Statement st = con.createStatement()) {
                st.execute("SET enable_seqscan = off");
                final List<String> lines = new ArrayList<>();
                try (java.sql.ResultSet rs = st.executeQuery("EXPLAIN " + query)) {
                    while (rs.next()) {
                        lines.add(rs.getString(1));
                    }
                }
                return String.join("\n", lines);
            }
        });
    }
}
