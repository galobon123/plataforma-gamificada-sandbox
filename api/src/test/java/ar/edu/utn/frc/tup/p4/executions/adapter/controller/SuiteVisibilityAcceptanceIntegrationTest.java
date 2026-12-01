package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.grading.adapter.FakeGradingPipeline;
import ar.edu.utn.frc.tup.p4.grading.adapter.GradingCoordinator;
import ar.edu.utn.frc.tup.p4.grading.domain.DispatchRecord;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.config.SuiteVisibility;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.TargetOption;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubContentsClient;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingPipeline;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.usecase.BuildGradingManifest;
import ar.edu.utn.frc.tup.p4.grading.usecase.PendingJobStep;
import ar.edu.utn.frc.tup.p4.grading.usecase.PipelineRouter;
import ar.edu.utn.frc.tup.p4.grading.usecase.PipelineTargetResolver;
import ar.edu.utn.frc.tup.p4.grading.usecase.RetryConfig;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobOutcomePorts;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobRetryPolicies;
import ar.edu.utn.frc.tup.p4.grading.usecase.RetryPolicy;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloader;
import ar.edu.utn.frc.tup.p4.grading.usecase.TestTarballs;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Acceptance integration tests for suite visibility across layers (HU-8.4-T5).
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
final class SuiteVisibilityAcceptanceIntegrationTest extends AbstractPostgresMigrationTest {

    /** Any 40-hex SHA; format required by domain types. */
    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    /** Shared JSON object mapper. */
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Fixed timestamp for reproducible dispatch execution. */
    private static final Instant FIXED_NOW = Instant.parse("2026-10-16T12:00:00Z");

    /** Valid YAML specifying visibility score and summing 100 points. */
    private static final String VALID_YAML_SCORE = """
            schemaVersion: 1
            profile: java21-junit
            suites:
              - id: ocultos
                name: "Casos ocultos"
                points: 100
                select: { classes: ["ej4.EdgeTest"] }
                scoring: proportional
                visibility: score
            """;

    /** Valid YAML without visibility, defaulting to tests and summing 100 points. */
    private static final String VALID_YAML_DEFAULT = """
            schemaVersion: 1
            profile: java21-junit
            suites:
              - id: basicos
                name: "Casos basicos"
                points: 100
                select: { classes: ["ej4.BasicTest"] }
                scoring: proportional
            """;

    /** Invalid YAML with unknown visibility value 'oculto' summing 100 points. */
    private static final String INVALID_YAML_VISIBILITY = """
            schemaVersion: 1
            profile: java21-junit
            suites:
              - id: basicos
                name: "Casos basicos"
                points: 100
                select: { classes: ["ej4.BasicTest"] }
                scoring: proportional
                visibility: oculto
            """;

    /** Agent result for a completed job with the ocultos suite. */
    private static final String FULL_RESULT = """
            {"status":"COMPLETED","compilation":{"status":"OK"},
             "suites":[{"id":"ocultos","status":"COMPLETED",
                        "discovered":[{"class_name":"ej4.EdgeTest","method_name":"nullInput"}]}],
             "tests":[{"suite":"ocultos","class_name":"ej4.EdgeTest","method_name":"nullInput",
                       "tags":["edge"],"status":"PASSED"}],
             "evidence":{"stdout":"","stderr":"","truncated":false}}
            """;

    /** Agent result for a completed job with the basicos suite. */
    private static final String BASIC_RESULT = """
            {"status":"COMPLETED","compilation":{"status":"OK"},
             "suites":[{"id":"basicos","status":"COMPLETED",
                        "discovered":[{"class_name":"ej4.BasicTest","method_name":"sumaPositivos"}]}],
             "tests":[{"suite":"basicos","class_name":"ej4.BasicTest","method_name":"sumaPositivos",
                       "tags":[],"status":"PASSED"}],
             "evidence":{"stdout":"","stderr":"","truncated":false}}
            """;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private GradingConfigParser parser;

    @Autowired
    private BuildGradingManifest buildGradingManifest;

    @Autowired
    private GradingCoordinator coordinator;

    private MockMvc mockMvc;

    @DynamicPropertySource
    static void datasourceProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("app.grading.coordinator.enabled", () -> "true");
        registry.add("app.grading.coordinator.fixed-delay-ms", () -> "3600000");
        registry.add("app.github.token", () -> "dummy");
    }

    /**
     * Stands in for GitHub and for the CI (parity with DryRunDispatchIntegrationTest).
     */
    @TestConfiguration
    static class Fakes {

        @Bean
        @Primary
        GitHubContentsClient fakeContentsClient() {
            final byte[] tarball = TestTarballs.tarGz(Map.of(
                    "docente-tests-abc/challenges/score/grading.yml", VALID_YAML_SCORE,
                    "docente-tests-abc/challenges/score/GeneratedChallengeTests.java", "class GeneratedChallengeTests {}",
                    "docente-tests-abc/challenges/default/grading.yml", VALID_YAML_DEFAULT,
                    "docente-tests-abc/challenges/default/GeneratedChallengeTests.java", "class GeneratedChallengeTests {}"));
            return (RepoRef ref) -> tarball;
        }

        @Bean
        GradingPipeline fakeJenkins() {
            return new FakeGradingPipeline(PipelineTargetKind.JENKINS);
        }
    }

    @BeforeEach
    void setUpMockMvc() {
        useAJenkinsDefaultTarget();
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .defaultRequest(TestServiceIdentity.withServiceIdentity(get("/")))
                .build();
    }

    /** The seeded default target is GitHub Actions; the fake CI of this test is Jenkins. */
    private void useAJenkinsDefaultTarget() {
        jdbcTemplate.update("UPDATE pipeline_target SET is_default = FALSE WHERE is_default");
        final int promoted = jdbcTemplate.update(
                "UPDATE pipeline_target SET is_default = TRUE, active = TRUE "
                        + "WHERE lower(name) = 'jenkins (test)'");
        if (promoted == 0) {
            jdbcTemplate.update("INSERT INTO pipeline_target (name, kind, repo, workflow, ref, base_url, "
                    + "credential_ref, active, is_default) VALUES ('Jenkins (test)', 'JENKINS', 'jenkins/grade', "
                    + "'grade', 'main', 'http://jenkins.invalid', 'env:JENKINS_TOKEN', TRUE, TRUE)");
        }
    }

    @Test
    void yamlWithScoreFlowsToTheGet() throws Exception {
        final GradingConfig config = parser.validateAndParse(VALID_YAML_SCORE);
        assertThat(config.getSuites()).hasSize(1);
        assertThat(config.getSuites().get(0).getVisibility()).isEqualTo(SuiteVisibility.SCORE);

        final UUID executionId = UUID.randomUUID();
        final Long jobId = insertPendingJob(executionId, "challenges/score");

        coordinator.runCycle();

        awaitPersistedConfig(jobId);

        completeJob(executionId, FULL_RESULT, "100", "100");

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.suites.length()").value(1))
                .andExpect(jsonPath("$.suites[0].id").value("ocultos"))
                .andExpect(jsonPath("$.suites[0].visibility").value("score"))
                .andExpect(jsonPath("$.suites[?(@.id=='ocultos')].visibility").value(contains("score")));
    }

    @Test
    void yamlWithoutVisibilityDefaultsToTests() throws Exception {
        final GradingConfig config = parser.validateAndParse(VALID_YAML_DEFAULT);
        assertThat(config.getSuites()).hasSize(1);
        assertThat(config.getSuites().get(0).getVisibility()).isEqualTo(SuiteVisibility.TESTS);

        final UUID executionId = UUID.randomUUID();
        final Long jobId = insertPendingJob(executionId, "challenges/default");

        coordinator.runCycle();

        awaitPersistedConfig(jobId);

        completeJob(executionId, BASIC_RESULT, "100", "100");

        mockMvc.perform(get("/api/sandbox/executions/{id}", executionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.suites.length()").value(1))
                .andExpect(jsonPath("$.suites[0].id").value("basicos"))
                .andExpect(jsonPath("$.suites[0].visibility").value("tests"))
                .andExpect(jsonPath("$.suites[?(@.id=='basicos')].visibility").value(contains("tests")));
    }

    @Test
    void storedConfigStillBuildsTheManifest() throws Exception {
        final UUID executionId = UUID.randomUUID();
        final Long jobId = insertPendingJob(executionId, "challenges/score");

        coordinator.runCycle();

        awaitPersistedConfig(jobId);

        final GradingManifest manifest = buildGradingManifest.build(jobId);

        assertThat(manifest).isNotNull();
        assertThat(manifest.jobId()).isEqualTo(String.valueOf(jobId));
        assertThat(manifest.suites()).hasSize(1);
        assertThat(manifest.suites().get(0).id()).isEqualTo("ocultos");
    }

    @Test
    void invalidValueIsRejectedOnValidate() throws Exception {
        final String body = JSON.writeValueAsString(Map.of("grading_config", INVALID_YAML_VISIBILITY));

        mockMvc.perform(TestServiceIdentity.withServiceIdentity(
                        post("/api/sandbox/grading/config/validate")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_INVALID_GRADING_CONFIG"))
                .andExpect(jsonPath("$.detail").value("The grading configuration has errors."))
                .andExpect(jsonPath("$.params.errorCount").value(1))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("suites[0].visibility"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_INVALID_VALUE"))
                .andExpect(jsonPath("$.errors[0].params.rule").value("UNKNOWN_VISIBILITY"))
                .andExpect(jsonPath("$.errors[0].params.allowed").value(contains("tests", "status", "score")));
    }

    @Test
    void invalidValueIsRejectedAtDispatch() {
        final Map<String, String> entries = new LinkedHashMap<>();
        entries.put("org-tests-abc/tests/generated/GeneratedChallengeTests.java", "class GeneratedChallengeTests {}");
        entries.put("org-tests-abc/tests/generated/grading.yml", INVALID_YAML_VISIBILITY);
        final byte[] testsTarball = TestTarballs.tarGz(entries);

        final RecordingWriter writer = new RecordingWriter();
        final FakeGradingPipeline pipeline = new FakeGradingPipeline();
        final PipelineTargets targets = Mockito.mock(PipelineTargets.class);
        final PipelineTargetResolver resolver = Mockito.mock(PipelineTargetResolver.class);
        Mockito.when(resolver.resolve(ArgumentMatchers.anyString(), ArgumentMatchers.anyString(), ArgumentMatchers.any()))
                .thenReturn(new TargetOption(1L, "default", PipelineTargetKind.GITHUB_ACTIONS, true, true));
        final PipelineRouter router = new PipelineRouter(List.of(pipeline), targets);
        final PendingJobStep step = new PendingJobStep(
                new TarballDownloader(ref -> ref.repo().equals("org/tests")
                        ? testsTarball
                        : ("tarball:" + ref.repo()).getBytes(StandardCharsets.UTF_8)),
                parser, router, resolver, new JobOutcomePorts(writer, () -> { }),
                new JobRetryPolicies(new RetryPolicy(new RetryConfig(3, Duration.ofSeconds(1), Duration.ofSeconds(30), 2)), new RetryPolicy(new RetryConfig(3, Duration.ofSeconds(1), Duration.ofSeconds(30), 2))),
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

        final GradingJob job = GradingJob.pending(7L, UUID.randomUUID(), new GradingInputs(
                new RepoRef("org/source", SHA), new RepoRef("org/tests", SHA), "tests/generated"));

        step.process(job);

        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(writer.infraFailed).containsExactly(7L);
        assertThat(pipeline.runsLaunched()).isZero();
    }

    /** The scheduler may claim the job before the manually invoked cycle does. */
    private void awaitPersistedConfig(final Long jobId) {
        await().atMost(5, SECONDS).untilAsserted(() -> {
            final String persistedConfig = jdbcTemplate.queryForObject(
                    "SELECT CAST(grading_config AS text) FROM grading_job WHERE job_id = ?",
                    String.class, jobId);
            assertThat(persistedConfig).isNotNull();
        });
    }

    private Long insertPendingJob(final UUID executionId, final String testsPath) {
        final String attemptId = "attempt-" + executionId;
        return jdbcTemplate.queryForObject(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, ?, 'owner/app', ?, 'owner/tests', ?, ?, "
                        + "'java21-junit', 'PENDING', 1) RETURNING job_id",
                Long.class,
                executionId, attemptId, SHA, SHA, testsPath);
    }

    private void completeJob(final UUID executionId, final String result, final String earned,
                             final String max) {
        jdbcTemplate.update(
                "UPDATE grading_job SET state = 'COMPLETED', result = ?::jsonb, "
                        + "score_earned = ?::numeric, score_max = ?::numeric WHERE execution_id = ?::uuid",
                result, earned, max, executionId);
    }

    /** Records what the step asked the store to write. */
    private static final class RecordingWriter implements GradingJobWriter {

        /** Jobs marked as infra failed. */
        private final List<Long> infraFailed = new ArrayList<>();

        @Override
        public boolean markDispatched(final GradingJob job, final DispatchRecord record) {
            return true;
        }

        @Override
        public boolean markInfraFailed(final GradingJob job) {
            infraFailed.add(job.getJobId());
            return true;
        }

        @Override
        public boolean incrementRetryCount(final GradingJob job, final Duration wait) {
            return true;
        }

        @Override
        public boolean incrementDispatchRetryCount(final GradingJob job, final Duration wait) {
            return true;
        }

        @Override
        public boolean markInfraFailedFromDispatched(final GradingJob job) {
            infraFailed.add(job.getJobId());
            return true;
        }

        @Override
        public boolean markTimedOutFromRunning(final GradingJob job) {
            return true;
        }

        @Override
        public boolean markRedispatchedFromDispatched(final GradingJob job) {
            return true;
        }

        @Override
        public boolean markRedispatchedFromPending(final GradingJob job) {
            return true;
        }
    }
}
