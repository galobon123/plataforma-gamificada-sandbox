package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Migration test for V29__align_java21_runner_digest.sql: the seeded
 * java21-junit profile must point to the runner digest the grading pipeline
 * pulls, otherwise the agent cannot create the runner container.
 */
class V29GradingProfileRunnerDigestMigrationIntegrationTest extends AbstractPostgresTest {

    private static final String RUNNER_REPO = "ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:";

    private static final String OLD_DIGEST = "ebc3624fd58a40d7fb4a5d7b3f41eedd8cf4017e11ea2a5ec959efda2f93442d";

    private static final String PIPELINE_DIGEST = "5accafed554b9e1dc3a8e88c3fdc935a2d3c3dbad90fdefdf494950571cccc65";

    private Flyway flyway() {
        return Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .cleanDisabled(false)
                .load();
    }

    private String seededImage() {
        final DriverManagerDataSource ds = new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        return new JdbcTemplate(ds).queryForObject(
                "SELECT image FROM grading_profile WHERE id = 'java21-junit'", String.class);
    }

    @Test
    void movesTheSeededProfileFromTheOldDigestToThePipelineDigest() {
        flyway().clean();
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .target(MigrationVersion.fromVersion("27"))
                .load()
                .migrate();
        assertThat(seededImage()).isEqualTo(RUNNER_REPO + OLD_DIGEST);

        flyway().migrate();

        assertThat(seededImage()).isEqualTo(RUNNER_REPO + PIPELINE_DIGEST);
    }

    @Test
    void leavesACustomImageUntouched() {
        flyway().clean();
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .target(MigrationVersion.fromVersion("27"))
                .load()
                .migrate();
        final String custom = RUNNER_REPO + "a".repeat(64);
        final DriverManagerDataSource ds = new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        new JdbcTemplate(ds).update("UPDATE grading_profile SET image = ? WHERE id = 'java21-junit'", custom);

        flyway().migrate();

        assertThat(seededImage()).isEqualTo(custom);
    }
}
