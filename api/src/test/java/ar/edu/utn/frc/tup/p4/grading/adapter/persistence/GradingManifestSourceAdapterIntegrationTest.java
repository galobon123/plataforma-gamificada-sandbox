package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestInputs;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingManifestSource;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfileTestFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import ar.edu.utn.frc.tup.p4.grading.usecase.BuildGradingManifest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU-3.1-T3 against real PostgreSQL: the manifest inputs of a job are read
 * back from grading_job, JSONB included, without loading the tarballs.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GradingManifestSourceAdapterIntegrationTest extends AbstractPostgresMigrationTest {

    static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Autowired
    private GradingManifestSource source;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private BuildGradingManifest buildGradingManifest;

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
    void readsTheManifestInputsOfAStoredJob() {
        final long jobId = insertJob("{\"profile\":\"java21-junit\",\"limits\":{\"timeoutSec\":60}}");

        final Optional<ManifestInputs> inputs = source.find(jobId);

        assertThat(inputs).isPresent();
        assertThat(inputs.get().jobId()).isEqualTo(jobId);
        assertThat(inputs.get().profileId()).isEqualTo("java21-junit");
        assertThat(inputs.get().testsPath()).isEqualTo("template/tests/generated");
        assertThat(inputs.get().gradingConfigJson()).contains("\"timeoutSec\"").contains("60");
    }

    @Test
    void nullGradingConfigComesBackAsNull() {
        final long jobId = insertJob(null);

        assertThat(source.find(jobId)).get().extracting(ManifestInputs::gradingConfigJson).isNull();
    }

    @Test
    void unknownJobIsEmpty() {
        assertThat(source.find(999_999L)).isEmpty();
    }

    @Test
    void storedGradingConfigProducesTheExpectedManifest() {
        // The JSON PendingJobStep stores for a grading.yml with one suite and a 60 s limit.
        final long jobId = insertJob("{\"schemaVersion\":1,\"profile\":\"java21-junit\","
                + "\"image\":\"ghcr.io/x/y@sha256:" + "b".repeat(64) + "\","
                + "\"limits\":{\"timeoutSec\":60},"
                + "\"suites\":[{\"id\":\"basicos\",\"name\":\"Basicos\",\"points\":100,"
                + "\"select\":{\"classes\":[\"ej4.BasicTest\"]},\"scoring\":\"proportional\"}]}");

        final GradingManifest m = buildGradingManifest.build(jobId);

        assertThat(m.jobId()).isEqualTo(Long.toString(jobId));
        assertThat(m.runner().image()).isEqualTo(GradingProfileTestFixtures.SEED.image());
        assertThat(m.runner().limits().timeoutSec()).isEqualTo(60);
        assertThat(m.runner().limits().memoryMb()).isEqualTo(1024);
        assertThat(m.runner().limits().pids()).isEqualTo(512);
        assertThat(m.material().testsPath()).isEqualTo("template/tests/generated");
        assertThat(m.suites()).containsExactly(new ManifestSuite("basicos", List.of("ej4.BasicTest"), null, 60));
        assertThat(m.result()).isEqualTo("/grading-jobs/" + jobId + "/result");

        final String runnerImageAfterBuild = jdbcTemplate.queryForObject(
                "SELECT runner_image FROM grading_job WHERE job_id = ?", String.class, jobId);
        assertThat(runnerImageAfterBuild).isEqualTo(GradingProfileTestFixtures.SEED.image());
    }

    @Test
    void freezesAndReadsBackImageAndSnapshotTogether() {
        final long jobId = insertJob("{\"profile\":\"java21-junit\"}");
        final ToolSnapshot snapshot = snapshotWith("a", "1.2.2");

        assertThat(source.find(jobId)).get().extracting(ManifestInputs::runnerImage).isNull();

        assertThat(source.freezeLegacyTool(jobId, snapshot)).isTrue();

        final Optional<ManifestInputs> inputs = source.find(jobId);
        assertThat(inputs).isPresent();
        assertThat(inputs.get().runnerImage()).isEqualTo(snapshot.image());
        assertThat(inputs.get().toolSnapshot()).isEqualTo(snapshot);

        final String fromDb = jdbcTemplate.queryForObject(
                "SELECT runner_image FROM grading_job WHERE job_id = ?", String.class, jobId);
        assertThat(fromDb).isEqualTo(snapshot.image());
    }

    @Test
    void aSecondFreezeLosesAndLeavesImageAndSnapshotUntouched() {
        final long jobId = insertJob("{\"profile\":\"java21-junit\"}");
        final ToolSnapshot winner = snapshotWith("a", "1.2.2");

        assertThat(source.freezeLegacyTool(jobId, winner)).isTrue();
        assertThat(source.freezeLegacyTool(jobId, snapshotWith("b", "9.9.9"))).isFalse();

        final ManifestInputs inputs = source.find(jobId).orElseThrow();
        assertThat(inputs.toolSnapshot()).isEqualTo(winner);
        assertThat(inputs.runnerImage()).isEqualTo(winner.image());
    }

    @Test
    void aRowThatAlreadyHasAnImageButNoSnapshotIsNotBackfilled() {
        final long jobId = insertJob("{\"profile\":\"java21-junit\"}");
        final String oldImage = "ghcr.io/test/old@sha256:" + "c".repeat(64);
        jdbcTemplate.update("UPDATE grading_job SET runner_image = ? WHERE job_id = ?", oldImage, jobId);

        assertThat(source.freezeLegacyTool(jobId, snapshotWith("a", "1.2.2"))).isFalse();

        final ManifestInputs inputs = source.find(jobId).orElseThrow();
        assertThat(inputs.runnerImage()).isEqualTo(oldImage);
        assertThat(inputs.toolSnapshot()).isNull();
    }

    private static ToolSnapshot snapshotWith(final String hex, final String version) {
        return new ToolSnapshot("ghcr.io/test/runner@sha256:" + hex.repeat(64), version, new java.math.BigDecimal("1.50"),
                128, 60, 512, 300, 1024);
    }

    long insertJob(final String config) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, grading_config, "
                        + "pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, ?, 'owner/app', ?, 'owner/tests', ?, 'template/tests/generated', "
                        + "'java21-junit', 'DISPATCHED', CAST(? AS jsonb), 1)",
                executionId, UUID.randomUUID().toString(), SHA, SHA, config);
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?::uuid", Long.class, executionId);
    }
}
