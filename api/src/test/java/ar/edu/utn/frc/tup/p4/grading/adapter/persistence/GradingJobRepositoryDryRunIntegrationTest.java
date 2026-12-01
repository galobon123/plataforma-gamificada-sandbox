package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU-9.2-T1: the two reads of the real path ({@code GET /executions/{id}} and the
 * replay by {@code (attempt_id, source_sha)}) must not see dry-runs.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GradingJobRepositoryDryRunIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private GradingJobRepository repository;

    @DynamicPropertySource
    static void datasourceProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.defer-datasource-initialization", () -> "false");
    }

    @BeforeEach
    void cleanTable() {
        jdbcTemplate.update("DELETE FROM grading_job");
    }

    @Test
    void findByExecutionIdIgnoresDryRuns() {
        final UUID dryRun = UUID.randomUUID();
        final UUID real = UUID.randomUUID();
        insertJob(dryRun, "att-dry", true);
        insertJob(real, "att-real", false);

        assertThat(repository.findByExecutionId(dryRun)).isEmpty();
        assertThat(repository.findByExecutionId(real)).isPresent();
    }

    @Test
    void findExecutionIdByAttemptIdAndSourceShaIgnoresDryRuns() {
        final UUID dryRun = UUID.randomUUID();
        insertJob(dryRun, "att-pair", true);

        assertThat(repository.findExecutionIdByAttemptIdAndSourceSha("att-pair", SHA)).isEmpty();

        final UUID real = UUID.randomUUID();
        insertJob(real, "att-pair", false);

        assertThat(repository.findExecutionIdByAttemptIdAndSourceSha("att-pair", SHA)).contains(real);
    }

    private void insertJob(final UUID executionId, final String attemptId, final boolean dryRun) {
        jdbcTemplate.update("INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, is_dry_run, "
                        + "draft_config, config_sha256, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/repo', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', ?, ?, ?, 1)",
                executionId, attemptId, SHA, SHA, dryRun, dryRun ? "{}" : null, dryRun ? "a".repeat(64) : null);
    }
}
