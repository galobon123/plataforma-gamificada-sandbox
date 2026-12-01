package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration tests for {@code V25__create_pipeline_target.sql} (HU-10.1-T1).
 */
class V25PipelineTargetMigrationIntegrationTest extends AbstractPostgresTest {

    private JdbcTemplate jdbcTemplate() {
        final DriverManagerDataSource dataSource = new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        return new JdbcTemplate(dataSource);
    }

    @BeforeEach
    void migrateFresh() {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .cleanDisabled(false)
                .load()
                .clean();
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load()
                .migrate();
    }

    @Test
    void seedsOneActiveDefaultGitHubActionsTarget() {
        // Also verify upgrading from a database already at V20
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .cleanDisabled(false)
                .load()
                .clean();
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .target(MigrationVersion.fromVersion("20"))
                .load()
                .migrate();
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load()
                .migrate();

        final List<Map<String, Object>> rows = jdbcTemplate().queryForList(
                "SELECT name, kind, repo, workflow, ref, base_url, credential_ref, "
                        + "oidc_repository_id, oidc_repository_owner_id, active, is_default, "
                        + "created_at, updated_at, updated_by FROM pipeline_target");

        assertThat(rows).hasSize(1);
        final Map<String, Object> seed = rows.getFirst();
        assertThat(seed.get("name")).isEqualTo("GitHub Actions (default)");
        assertThat(seed.get("kind")).isEqualTo("GITHUB_ACTIONS");
        assertThat(seed.get("repo")).isEqualTo("usuario-demo/tpi-grading-pipeline");
        assertThat(seed.get("workflow")).isEqualTo("grade.yml");
        assertThat(seed.get("ref")).isEqualTo("main");
        assertThat(seed.get("base_url")).isNull();
        assertThat(seed.get("credential_ref")).isEqualTo("env:GITHUB_ACTIONS_TOKEN");
        assertThat(seed.get("oidc_repository_id")).isNull();
        assertThat(seed.get("oidc_repository_owner_id")).isNull();
        assertThat(seed.get("active")).isEqualTo(true);
        assertThat(seed.get("is_default")).isEqualTo(true);
        assertThat(seed.get("created_at")).isNotNull();
        assertThat(seed.get("updated_at")).isNotNull();
        assertThat(seed.get("updated_by")).isNull();
    }

    @Test
    void rejectsASecondDefaultTarget() {
        final JdbcTemplate jdbc = jdbcTemplate();

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO pipeline_target "
                        + "(name, kind, repo, workflow, ref, credential_ref, active, is_default) "
                        + "VALUES ('Second Default', 'GITHUB_ACTIONS', 'org/repo', 'grade.yml', "
                        + "'main', 'env:GITHUB_ACTIONS_TOKEN', TRUE, TRUE)"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_pipeline_target_default");
    }

    @Test
    void rejectsAnInactiveDefault() {
        final JdbcTemplate jdbc = jdbcTemplate();

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE pipeline_target SET active = FALSE WHERE is_default = TRUE"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_pipeline_target_default_active");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "ghp_abc123",
        "env:lower",
        "env:AB",
        "file:/etc/passwd"
    })
    void rejectsACredentialRefThatIsNotAnEnvReference(final String invalidCredentialRef) {
        final JdbcTemplate jdbc = jdbcTemplate();

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO pipeline_target "
                        + "(name, kind, repo, workflow, ref, credential_ref, active, is_default) "
                        + "VALUES ('Bad Cred', 'GITHUB_ACTIONS', 'org/repo', 'grade.yml', "
                        + "'main', ?, TRUE, FALSE)",
                invalidCredentialRef))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_pipeline_target_credential_ref");
    }

    @Test
    void rejectsJenkinsWithoutBaseUrl() {
        final JdbcTemplate jdbc = jdbcTemplate();

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO pipeline_target "
                        + "(name, kind, repo, workflow, ref, base_url, credential_ref, active, is_default) "
                        + "VALUES ('Jenkins No URL', 'JENKINS', 'org/repo', 'job', "
                        + "'main', NULL, 'env:JENKINS_API_TOKEN', TRUE, FALSE)"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_pipeline_target_jenkins_url");
    }

    @Test
    void rejectsDuplicateNamesIgnoringCase() {
        final JdbcTemplate jdbc = jdbcTemplate();

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO pipeline_target "
                        + "(name, kind, repo, workflow, ref, credential_ref, active, is_default) "
                        + "VALUES ('github actions (default)', 'GITHUB_ACTIONS', 'org/repo', "
                        + "'grade.yml', 'main', 'env:GITHUB_ACTIONS_TOKEN', TRUE, FALSE)"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_pipeline_target_name");
    }

    @Test
    void rejectsAnUnknownKind() {
        final JdbcTemplate jdbc = jdbcTemplate();

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO pipeline_target "
                        + "(name, kind, repo, workflow, ref, credential_ref, active, is_default) "
                        + "VALUES ('Local Docker', 'LOCAL_DOCKER', 'org/repo', 'grade.yml', "
                        + "'main', 'env:GITHUB_ACTIONS_TOKEN', TRUE, FALSE)"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_pipeline_target_kind");
    }
}
