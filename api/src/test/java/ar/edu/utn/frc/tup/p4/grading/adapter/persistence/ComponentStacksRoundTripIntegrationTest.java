package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import ar.edu.utn.frc.tup.p4.executions.domain.AcceptedJobExtras;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.executions.domain.port.GradingJobRegistry;
import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.JacksonManifestWireSize;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.GradingManifestResponse;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlanSource;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestInputs;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PendingGradingJobs;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import ar.edu.utn.frc.tup.p4.grading.usecase.BuildGradingManifest;
import ar.edu.utn.frc.tup.p4.grading.usecase.CompositionPlanReader;
import ar.edu.utn.frc.tup.p4.grading.usecase.TestTarballs;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Accept to manifest against real PostgreSQL: the component stacks a request declares are stored with the job
 * (V52), come back when the coordinator claims it, are read by the stored plan source, and make the manifest carry
 * {@code dotnet_web}. A job accepted without them has a NULL column and the manifest it always had.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ComponentStacksRoundTripIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    private static final String PROFILE = "dotnet10-mstest";

    private static final String IMAGE = "ghcr.io/test/runner@sha256:" + "c".repeat(64);

    private static final String CONFIG = "{\"schemaVersion\":1,\"profile\":\"" + PROFILE + "\",\"suites\":["
            + "{\"id\":\"api-suite\",\"name\":\"Api\",\"points\":100,\"select\":{\"classes\":[\"Api.Tests\"]},"
            + "\"scoring\":\"proportional\"}],\"suite_to_component\":{\"api-suite\":\"api\"}}";

    private static final String EVALUATION = "{\"composition_version\": 2, \"selected_components\": [\"api\"],"
            + " \"components\": [{\"component_id\": \"api\", \"hidden_tests\": []}]}";

    @Autowired
    private GradingJobRegistry registry;

    @Autowired
    private PendingGradingJobs pendingJobs;

    @Autowired
    private CompositionPlanSource planSource;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private GradingJobRepository repository;

    @DynamicPropertySource
    static void datasourceProperties(final DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", postgres::getJdbcUrl);
        properties.add("spring.datasource.username", postgres::getUsername);
        properties.add("spring.datasource.password", postgres::getPassword);
        properties.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        properties.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        properties.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        properties.add("spring.jpa.defer-datasource-initialization", () -> "false");
    }

    @BeforeEach
    void cleanAndSeedTheDotnetProfile() {
        jdbc.update("DELETE FROM grading_job");
        final String columns = String.join(", ", jdbc.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name = 'grading_profile' "
                        + "AND column_name <> 'id' ORDER BY ordinal_position", String.class));
        jdbc.update("DELETE FROM grading_profile WHERE id = ?", PROFILE);
        jdbc.update("INSERT INTO grading_profile (id, " + columns + ") SELECT ?, " + columns
                + " FROM grading_profile WHERE id = 'java21-junit'", PROFILE);
    }

    private long accept(final String attemptId, final Map<String, String> stacks) {
        final UUID executionId = UUID.randomUUID();
        final GradingInputs inputs = new GradingInputs(new RepoRef("owner/app", SHA), new RepoRef("owner/tests", SHA),
                "ej1");
        registry.insertPendingJob(executionId, attemptId, PROFILE, inputs,
                new AcceptedJobExtras(null, null, stacks), TestOrganizationIds.ORGANIZATION_ID);
        return jdbc.queryForObject("SELECT job_id FROM grading_job WHERE execution_id = ?::uuid", Long.class,
                executionId);
    }

    // What the dispatch step stores once it has validated the job grading.yml and downloaded the tests.
    private void dispatchInputs(final long jobId) {
        jdbc.update("UPDATE grading_job SET grading_config = CAST(? AS jsonb), tests_tarball = ? WHERE job_id = ?",
                CONFIG, TestTarballs.tarGz(Map.of("org-tests-abc/" + CompositionPlanReader.EVALUATION_PATH,
                        EVALUATION)), jobId);
    }

    private static GradingManifest manifestWith(final long jobId, final CompositionPlanSource plans) {
        final ToolSnapshot snapshot = new ToolSnapshot(IMAGE, "1.0", new BigDecimal("1.00"), 128, 30, 512, 60, 1024,
                "DOTNET");
        final ManifestInputs inputs = new ManifestInputs(jobId, PROFILE, "tests", CONFIG, IMAGE, snapshot);
        final GradingProfileCatalog catalog = GradingProfileFixtures.catalog();
        return new BuildGradingManifest(id -> Optional.of(inputs), GradingProfileFixtures.parser(catalog), catalog,
                new JacksonManifestWireSize(), 1_048_576, 10_485_760L, plans).build(jobId);
    }

    private static String wire(final GradingManifest manifest) throws Exception {
        return new ObjectMapper().writeValueAsString(GradingManifestResponse.from(manifest));
    }

    @Test
    @DisplayName("accept stores the stacks, claim returns them, the plan source reads them, the manifest is dotnet_web")
    void stacksTravelFromAcceptToTheManifest() throws Exception {
        final long jobId = accept("att-web", Map.of("api", "aspnet-core"));
        dispatchInputs(jobId);

        assertThat(jdbc.queryForObject("SELECT component_stacks ->> 'api' FROM grading_job WHERE job_id = ?",
                String.class, jobId)).isEqualTo("aspnet-core");
        final List<GradingJob> claimed = pendingJobs.fetchPending(10);
        assertThat(claimed).hasSize(1);
        assertThat(claimed.get(0).getComponentStacks()).isEqualTo(Map.of("api", "aspnet-core"));
        assertThat(planSource.planOf(jobId).orElseThrow().stackOf("api")).contains("aspnet-core");

        final GradingManifest manifest = manifestWith(jobId, planSource);
        assertThat(manifest.runner().kind()).isEqualTo(RunnerKind.DOTNET_WEB);
        assertThat(wire(manifest)).contains("\"kind\":\"dotnet_web\"");
    }


    @Test
    @DisplayName("the stacks survive a regrade of the execution: the job goes back to PENDING and keeps them")
    void stacksSurviveARegrade() throws Exception {
        final long jobId = accept("att-regrade", Map.of("api", "aspnet-core"));
        dispatchInputs(jobId);
        final UUID executionId = jdbc.queryForObject("SELECT execution_id FROM grading_job WHERE job_id = ?",
                UUID.class, jobId);
        jdbc.update("INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, "
                + "idempotency_key, status) VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'student-1', "
                + "'course-1', ?, 'INTERNAL_ERROR')", executionId, PROFILE, "key-" + executionId);
        jdbc.update("UPDATE grading_job SET state = 'INFRA_FAILED' WHERE job_id = ?", jobId);

        assertThat(repository.regradeInternalError(executionId)).isEqualTo(1);

        assertThat(jdbc.queryForObject("SELECT state FROM grading_job WHERE job_id = ?", String.class, jobId))
                .isEqualTo("PENDING");
        assertThat(pendingJobs.fetchPending(10).get(0).getComponentStacks()).isEqualTo(Map.of("api", "aspnet-core"));
    }
    @Test
    @DisplayName("a job accepted without stacks keeps a NULL column and the byte for byte manifest it always had")
    void noStacksKeepsTheLegacyJobAndManifest() throws Exception {
        final long jobId = accept("att-plain", Map.of());
        dispatchInputs(jobId);

        assertThat(jdbc.queryForObject("SELECT component_stacks IS NULL FROM grading_job WHERE job_id = ?",
                Boolean.class, jobId)).isTrue();
        assertThat(pendingJobs.fetchPending(10).get(0).getComponentStacks()).isEmpty();
        assertThat(planSource.planOf(jobId).orElseThrow().stackOf("api")).isEmpty();

        // The same inputs with a plan that never heard of stacks: the code path before this change.
        final CompositionPlan legacyPlan = CompositionPlan.of(List.of("api"), List.of("api"),
                Map.of("api-suite", "api"), Map.of());
        final GradingManifest manifest = manifestWith(jobId, planSource);
        assertThat(manifest.runner().kind()).isEqualTo(RunnerKind.DOTNET);
        assertThat(wire(manifest)).isEqualTo(wire(manifestWith(jobId, id -> Optional.of(legacyPlan))));
    }
}
