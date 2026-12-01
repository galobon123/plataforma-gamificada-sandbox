package ar.edu.utn.frc.tup.p4.grading.usecase;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import ar.edu.utn.frc.tup.p4.grading.adapter.FakeGradingPipeline;
import ar.edu.utn.frc.tup.p4.grading.domain.DispatchRecord;
import ar.edu.utn.frc.tup.p4.executions.domain.FailureCause;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchMetrics;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DownloadFailures;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubContentsClient;
import ar.edu.utn.frc.tup.p4.grading.domain.TargetOption;
import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDownloadException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDownloadException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshotUnreadableException;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import java.math.BigDecimal;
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
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;

/** One PENDING job through one step, with fakes for GitHub and the store. */
class PendingJobStepTest {

    private static final String SHA = "3f9a1c2e3f9a1c2e3f9a1c2e3f9a1c2e3f9a1c2e";
    private static final int MAX_ATTEMPTS = 3;
    private static final Instant NOW = Instant.parse("2026-10-08T12:00:00Z");

    /** Serves a fixed tarball per repo, or fails for the repos listed. */
    private static final class FakeGitHub implements GitHubContentsClient {

        private final List<String> fetched = new ArrayList<>();
        private String transientFor;
        private String permanentFor;
        private byte[] testsTarball;

        @Override
        public byte[] fetchTarball(final RepoRef ref) {
            fetched.add(ref.repo());
            if (ref.repo().equals(transientFor)) {
                throw new TransientDownloadException("github down");
            }
            if (ref.repo().equals(permanentFor)) {
                throw new PermanentDownloadException("gone");
            }
            if (ref.repo().equals("org/tests") && testsTarball != null) {
                return testsTarball;
            }
            return ("tarball:" + ref.repo()).getBytes(StandardCharsets.UTF_8);
        }
    }

    /** Records what the step asked the store to write. */
    private static final class RecordingWriter implements GradingJobWriter {

        private final List<Long> infraFailed = new ArrayList<>();
        private final List<Long> redispatched = new ArrayList<>();
        private boolean wonTheRedispatch = true;
        private final List<DispatchRecord> dispatched = new ArrayList<>();
        private int increments;
        private final List<Duration> waits = new ArrayList<>();
        private int dispatchIncrements;
        private final List<Duration> dispatchWaits = new ArrayList<>();
        private int parks;
        private final List<Duration> parkWaits = new ArrayList<>();
        private boolean wonTheWrite = true;
        private boolean wonTheIncrement = true;
        private boolean wonTheInfraFailedWrite = true;

        @Override
        public boolean markDispatched(final GradingJob job, final DispatchRecord record) {
            dispatched.add(record);
            return wonTheWrite;
        }

        @Override
        public boolean markInfraFailed(final GradingJob job) {
            infraFailed.add(job.getJobId());
            return wonTheInfraFailedWrite;
        }

        @Override
        public boolean incrementRetryCount(final GradingJob job, final Duration wait) {
            increments++;
            waits.add(wait);
            return wonTheIncrement;
        }

        @Override
        public boolean incrementDispatchRetryCount(final GradingJob job, final Duration wait) {
            dispatchIncrements++;
            dispatchWaits.add(wait);
            return wonTheIncrement;
        }

        @Override
        public boolean parkPending(final GradingJob job, final Duration wait) {
            parks++;
            parkWaits.add(wait);
            return wonTheIncrement;
        }

        @Override
        public boolean markInfraFailedFromDispatched(final GradingJob job) {
            infraFailed.add(job.getJobId());
            return wonTheWrite;
        }

        @Override
        public boolean markTimedOutFromRunning(final GradingJob job) {
            return wonTheWrite;
        }

        @Override
        public boolean markRedispatchedFromDispatched(final GradingJob job) {
            return wonTheWrite;
        }

        @Override
        public boolean markRedispatchedFromPending(final GradingJob job) {
            redispatched.add(job.getJobId());
            return wonTheRedispatch;
        }
    }

    /** Counts the download failures the step reports (#461). */
    private static final class CountingDownloadFailures implements DownloadFailures {

        private int recorded;

        @Override
        public void recordFailure() {
            recorded++;
        }
    }

    @org.junit.jupiter.api.BeforeEach
    void setup() {
        // By default there is no active target of the other kind (the pre-HU-5.6-T8 behavior).
        org.mockito.Mockito.when(resolver.resolveOtherKind(org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new NoPipelineTargetAvailableException("no other kind"));
        org.mockito.Mockito.when(targets.findById(1L)).thenReturn(java.util.Optional.of(TARGET));
        org.mockito.Mockito.when(resolver.resolve(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any())).thenReturn(new TargetOption(1L, "default", PipelineTargetKind.GITHUB_ACTIONS, true, true));
    }

    private final FakeGitHub github = new FakeGitHub();
    private final RecordingWriter writer = new RecordingWriter();
    private final CountingDownloadFailures downloadFailures = new CountingDownloadFailures();
    private final FakeGradingPipeline pipeline = new FakeGradingPipeline();

    {
        testsTarballWith(VALID_YAML);
    }
    private static final PipelineTarget TARGET = new PipelineTarget(1L, "default", PipelineTargetKind.GITHUB_ACTIONS,
            "org/tests", "workflow.yml", "main", null, "env:GITHUB_TOKEN", null, null, true, true, null, null, "test");

    private final PipelineTargets targets = org.mockito.Mockito.mock(PipelineTargets.class);
    private final PipelineTargetResolver resolver = org.mockito.Mockito.mock(PipelineTargetResolver.class);
    private final PipelineRouter router = new PipelineRouter(java.util.List.of(pipeline), targets);

    private final PendingJobStep step = new PendingJobStep(
            new TarballDownloader(github), GradingProfileFixtures.parser(), router, resolver,
            new JobOutcomePorts(writer, downloadFailures),
            new JobRetryPolicies(new RetryPolicy(new RetryConfig(MAX_ATTEMPTS, Duration.ofSeconds(1), Duration.ofSeconds(30), 2)), new RetryPolicy(new RetryConfig(MAX_ATTEMPTS, Duration.ofSeconds(1), Duration.ofSeconds(30), 2))),
            Clock.fixed(NOW, ZoneOffset.UTC));

    private static final String VALID_YAML = """
            schemaVersion: 1
            profile: java21-junit
            image: runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa
            suites:
              - id: basicos
                name: "Casos basicos"
                points: 100
                select: { classes: ["ej4.BasicTest"] }
                scoring: proportional
            """;

    private void testsTarballWith(final String yaml) {
        final Map<String, String> entries = new LinkedHashMap<>();
        entries.put("org-tests-abc/tests/generated/GeneratedChallengeTests.java", "class GeneratedChallengeTests {}");
        entries.put("org-tests-abc/tests/generated/grading.yml", yaml);
        github.testsTarball = TestTarballs.tarGz(entries);
    }

    private static GradingJob job() {
        return jobWithTestsPath("tests/generated");
    }

    private static GradingJob jobWithRetryCount(final int retryCount) {
        return GradingJob.pending(7L, UUID.randomUUID(), new GradingInputs(
                new RepoRef("org/source", SHA), new RepoRef("org/tests", SHA), "tests/generated"), retryCount);
    }

    private static GradingJob jobWithCounters(final int retryCount, final int dispatchRetryCount) {
        return GradingJob.pending(7L, UUID.randomUUID(), new GradingInputs(
                new RepoRef("org/source", SHA), new RepoRef("org/tests", SHA), "tests/generated"),
                new ar.edu.utn.frc.tup.p4.grading.domain.JobAttempts(retryCount, dispatchRetryCount), null);
    }

    private static GradingJob jobWithTestsPath(final String testsPath) {
        return GradingJob.pending(7L, UUID.randomUUID(), new GradingInputs(
                new RepoRef("org/source", SHA), new RepoRef("org/tests", SHA), testsPath));
    }

    private static GradingJob dryRunJob(final String draft, final int retryCount) {
        return GradingJob.pending(7L, UUID.randomUUID(), new GradingInputs(
                new RepoRef("org/source", SHA), new RepoRef("org/tests", SHA), "tests/generated"),
                retryCount, draft);
    }

    private void testsTarballWithoutGradingYml() {
        final Map<String, String> entries = new LinkedHashMap<>();
        entries.put("org-tests-abc/tests/generated/GeneratedChallengeTests.java", "class GeneratedChallengeTests {}");
        github.testsTarball = TestTarballs.tarGz(entries);
    }

    @Test
    void dryRunJobDispatchesWithTheDraftEvenIfTheTarballHasNoGradingYml() {
        testsTarballWithoutGradingYml();
        final GradingJob job = dryRunJob(VALID_YAML, 0);

        step.process(job);

        assertThat(job.getState()).isEqualTo(GradingJobState.DISPATCHED);
        assertThat(writer.infraFailed).isEmpty();
        assertThat(writer.dispatched).hasSize(1);
        assertThat(writer.dispatched.get(0).gradingConfigJson()).contains("\"profile\":\"java21-junit\"");
    }

    @Test
    void dryRunJobPrefersTheDraftOverADifferentGradingYmlInTheTarball() {
        testsTarballWith(VALID_YAML.replace("id: basicos", "id: delTarball"));

        step.process(dryRunJob(VALID_YAML, 0));

        assertThat(writer.dispatched).hasSize(1);
        assertThat(writer.dispatched.get(0).gradingConfigJson())
                .contains("\"id\":\"basicos\"")
                .doesNotContain("delTarball");
    }

    @Test
    void dryRunJobWithAnInvalidDraftEndsInfraFailed() {
        final GradingJob job = dryRunJob("schemaVersion: 99\n", 0);

        step.process(job);

        assertThat(writer.infraFailed).containsExactly(7L);
        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(pipeline.runsLaunched()).isZero();
        assertThat(writer.dispatched).isEmpty();
    }

    // HU-12.3-T3: analysis is another evaluation, never a block of the tests grading.yml.
    @Test
    void aGradingYmlMixingAnAnalysisBlockEndsInvalidGradingConfigWithoutDispatch() {
        testsTarballWith(VALID_YAML + "analysis:\n  tool: pmd\n  rules: [GodClass]\n");
        final GradingJob job = job();

        step.process(job);

        assertThat(writer.infraFailed).containsExactly(7L);
        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(job.getFailureCause().isRetryable()).isFalse();
        assertThat(pipeline.runsLaunched()).isZero();
        assertThat(writer.dispatched).isEmpty();
    }

    private static final String EVALUATION = "{\"composition_version\": 2, \"selected_components\": [\"api-a\"],"
            + " \"components\": [{\"component_id\": \"api-a\", \"hidden_tests\": []}]}";

    private void testsTarballWithEvaluation(final String yaml, final String evaluation) {
        final Map<String, String> entries = new LinkedHashMap<>();
        entries.put("org-tests-abc/tests/generated/GeneratedChallengeTests.java", "class GeneratedChallengeTests {}");
        entries.put("org-tests-abc/tests/generated/grading.yml", yaml);
        entries.put("org-tests-abc/" + CompositionPlanReader.EVALUATION_PATH, evaluation);
        github.testsTarball = TestTarballs.tarGz(entries);
    }

    // Option A: the plan is read back from the persisted tests tarball and grading_config, so a broken
    // composition is refused here, before dispatch, as the teacher's configuration error.
    @Test
    void aCompositionEvaluationWithoutSuiteToComponentEndsInvalidGradingConfigWithoutDispatch() {
        testsTarballWithEvaluation(VALID_YAML, EVALUATION);
        final GradingJob job = job();

        step.process(job);

        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(pipeline.runsLaunched()).isZero();
        assertThat(writer.dispatched).isEmpty();
    }

    private PendingJobStep compositionStep(final boolean compositionEnabled) {
        final RetryPolicy retry = new RetryPolicy(new RetryConfig(MAX_ATTEMPTS, Duration.ofSeconds(1),
                Duration.ofSeconds(30), 2));
        return new PendingJobStep(new TarballDownloader(github), GradingProfileFixtures.parser(), router, resolver,
                new JobOutcomePorts(writer, downloadFailures), new JobRetryPolicies(retry, retry),
                Clock.fixed(NOW, ZoneOffset.UTC)).withCompositionGrading(compositionEnabled);
    }

    // The spring-boot stack only runs the java21-spring profile: the default catalog of compositionStep() only
    // knows java21-junit, so a job declaring java21-spring needs its own catalog.
    private PendingJobStep compositionStepForSpring() {
        final RetryPolicy retry = new RetryPolicy(new RetryConfig(MAX_ATTEMPTS, Duration.ofSeconds(1),
                Duration.ofSeconds(30), 2));
        return new PendingJobStep(new TarballDownloader(github),
                GradingProfileFixtures.parser(GradingProfileFixtures.catalog(GradingProfileFixtures.JAVA_SPRING)),
                router, resolver, new JobOutcomePorts(writer, downloadFailures), new JobRetryPolicies(retry, retry),
                Clock.fixed(NOW, ZoneOffset.UTC)).withCompositionGrading(true);
    }

    // With composition grading off no agent can claim a v2 manifest: dispatching would only burn a run and leave
    // the job to the not-claimed watchdog, so it ends here instead.
    @Test
    void aValidCompositionEndsInfraFailedWithoutDispatchWhileCompositionGradingIsDisabled() {
        testsTarballWithEvaluation(VALID_YAML + "suite_to_component:\n  basicos: api-a\n", EVALUATION);
        final GradingJob job = job();

        compositionStep(false).process(job);

        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(pipeline.runsLaunched()).isZero();
        assertThat(writer.dispatched).isEmpty();
    }

    @Test
    void aValidCompositionIsDispatchedKeepingSuiteToComponentInTheStoredConfig() {
        testsTarballWithEvaluation(VALID_YAML + "suite_to_component:\n  basicos: api-a\n", EVALUATION);

        compositionStep(true).process(job());

        assertThat(writer.infraFailed).isEmpty();
        assertThat(writer.dispatched).hasSize(1);
        assertThat(writer.dispatched.get(0).gradingConfigJson()).contains("\"suite_to_component\":{\"basicos\":\"api-a\"}");
    }

    // A stack the job cannot run is refused here, before a CI run is burned, as the teacher's configuration error.
    // The stack comes from the dispatch (component_stacks); the evaluation file never decides.
    private void withCompositionTests(final String evaluationStackId) {
        withCompositionTests(evaluationStackId, VALID_YAML);
    }

    // The spring-boot stack only runs the java21-spring profile (web-stacks-v1.json), not the console
    // java21-junit one that VALID_YAML otherwise declares.
    private void withCompositionTestsForSpring(final String evaluationStackId) {
        withCompositionTests(evaluationStackId, VALID_YAML.replace("profile: java21-junit", "profile: java21-spring"));
    }

    private void withCompositionTests(final String evaluationStackId, final String yaml) {
        final String api = evaluationStackId == null ? "{\"component_id\": \"api-a\","
                : "{\"component_id\": \"api-a\", \"stack_id\": \"" + evaluationStackId + "\",";
        testsTarballWithEvaluation(yaml + "suite_to_component:\n  basicos: api-a\n",
                EVALUATION.replace("{\"component_id\": \"api-a\",", api));
    }

    private static GradingJob jobWithStacks(final Map<String, String> stacks) {
        return job().withComponentStacks(stacks);
    }

    @Test
    void aServiceStackOfAnotherProfileEndsInvalidGradingConfigWithoutDispatch() {
        withCompositionTests(null);
        final GradingJob job = jobWithStacks(Map.of("api-a", "aspnet-core"));

        compositionStep(true).process(job);

        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(writer.dispatched).isEmpty();
    }

    @Test
    void anUnknownDispatchStackEndsInvalidGradingConfigWithoutDispatch() {
        withCompositionTests(null);
        final GradingJob job = jobWithStacks(Map.of("api-a", "rails"));

        compositionStep(true).process(job);

        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(writer.dispatched).isEmpty();
    }

    @Test
    void aServiceStackOfTheJobProfileIsDispatched() {
        withCompositionTestsForSpring(null);

        compositionStepForSpring().process(jobWithStacks(Map.of("api-a", "spring-boot")));

        assertThat(writer.infraFailed).isEmpty();
        assertThat(writer.dispatched).hasSize(1);
    }

    @Test
    void anEvaluationStackEqualToTheDispatchOneIsDispatched() {
        withCompositionTestsForSpring("spring-boot");

        compositionStepForSpring().process(jobWithStacks(Map.of("api-a", "spring-boot")));

        assertThat(writer.infraFailed).isEmpty();
        assertThat(writer.dispatched).hasSize(1);
    }

    @Test
    void anEvaluationStackDifferentFromTheDispatchOneEndsInvalidGradingConfigWithoutDispatch() {
        withCompositionTests("aspnet-core");
        final GradingJob job = jobWithStacks(Map.of("api-a", "spring-boot"));

        compositionStep(true).process(job);

        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(writer.dispatched).isEmpty();
    }

    @Test
    void anEvaluationStackWithoutDispatchStacksNeverDecidesAndEndsInvalidGradingConfig() {
        withCompositionTests("spring-boot");
        final GradingJob job = job();

        compositionStep(true).process(job);

        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(writer.dispatched).isEmpty();
    }

    @Test
    void stacksOnAV1JobEndInvalidGradingConfigWithoutDispatch() {
        final GradingJob job = jobWithStacks(Map.of("api-a", "spring-boot"));

        step.process(job);

        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(writer.dispatched).isEmpty();
    }

    @Test
    void aV1JobWithoutStacksIsDispatchedAsBefore() {
        step.process(job());

        assertThat(writer.infraFailed).isEmpty();
        assertThat(writer.dispatched).hasSize(1);
    }

    // #725 PR-5b: a per-component job freezes each selected component's own catalog data at dispatch, the same
    // way the job's own profile is already frozen at accept, so a later manifest build stays deterministic across
    // replays. A component with no stack of its own needs no entry: it reuses the job's own tool_snapshot.
    private static final String TWO_COMPONENT_EVALUATION = "{\"composition_version\": 2, "
            + "\"selected_components\": [\"api-a\", \"web-ui\"], "
            + "\"components\": [{\"component_id\": \"api-a\", \"source_root\": \"backend/api-a\", \"hidden_tests\": []}, "
            + "{\"component_id\": \"web-ui\", \"source_root\": \"frontend/web-ui\", \"hidden_tests\": []}]}";

    private static final String TWO_COMPONENT_YAML = """
            schemaVersion: 1
            profile: java21-junit
            image: runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa
            suites:
              - id: basicos
                name: "Casos basicos"
                points: 50
                select: { classes: ["ej4.BasicTest"] }
                scoring: proportional
              - id: extra
                name: "Extra"
                points: 50
                select: { classes: ["ej4.ExtraTest"] }
                scoring: proportional
            suite_to_component:
              basicos: api-a
              extra: web-ui
            """;

    private static final String V2_EVALUATION = "{\"composition_version\": 2, "
            + "\"selected_components\": [\"api-a\", \"web-ui\"], "
            + "\"components\": [{\"component_id\": \"api-a\", \"hidden_tests\": []}, "
            + "{\"component_id\": \"web-ui\", \"hidden_tests\": []}]}";

    private static final String V2_VITEST_YAML = """
            schemaVersion: 1
            profile: node22-vitest
            image: runner-node22-vitest@sha256:5896a2f441065c71d6006f1d2348507567794bfa
            suites:
              - id: basicos
                name: "Basicos"
                points: 50
                select: { classes: ["basicos.test.js"] }
                scoring: proportional
              - id: extra
                name: "Extra"
                points: 50
                select: { classes: ["extra.test.js"] }
                scoring: proportional
            suite_to_component:
              basicos: api-a
              extra: web-ui
            """;

    private PendingJobStep perComponentStep(final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog,
                                            final int maxComponents) {
        final RetryPolicy retry = new RetryPolicy(new RetryConfig(MAX_ATTEMPTS, Duration.ofSeconds(1),
                Duration.ofSeconds(30), 2));
        return new PendingJobStep(new TarballDownloader(github), GradingProfileFixtures.parser(catalog), router,
                resolver, new JobOutcomePorts(writer, downloadFailures), new JobRetryPolicies(retry, retry),
                Clock.fixed(NOW, ZoneOffset.UTC))
                .withCompositionGrading(true)
                .withPerComponentGrading(true, maxComponents, catalog);
    }

    @Test
    void aV1JobIsStillDispatchedAsBeforeWithBothCompositionFlagsOn() {
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog =
                GradingProfileFixtures.catalog(GradingProfileFixtures.JAVA21_DEFAULT);

        perComponentStep(catalog, 4).process(job());

        assertThat(writer.infraFailed).isEmpty();
        assertThat(writer.dispatched).hasSize(1);
    }

    @Test
    void aPerComponentJobFreezesOnlyTheComponentWithItsOwnDifferentProfile() {
        testsTarballWithEvaluation(TWO_COMPONENT_YAML, TWO_COMPONENT_EVALUATION);
        final GradingJob job = jobWithStacks(Map.of("api-a", "spring-boot")).withFrozenTool("java21-junit", FROZEN);
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog = GradingProfileFixtures.catalog(
                GradingProfileFixtures.JAVA21_DEFAULT, GradingProfileFixtures.JAVA_SPRING);

        perComponentStep(catalog, 4).process(job);

        assertThat(writer.infraFailed).isEmpty();
        assertThat(writer.dispatched).hasSize(1);
        final Map<String, ToolSnapshot> frozenComponents = writer.dispatched.get(0).componentToolSnapshots();
        assertThat(frozenComponents).containsOnlyKeys("api-a");
        assertThat(frozenComponents.get("api-a").image()).isEqualTo(GradingProfileFixtures.JAVA_SPRING.image());
    }

    @Test
    void aPerComponentJobWithNoComponentOwnStackDispatchesWithNoFrozenComponents() {
        testsTarballWithEvaluation(TWO_COMPONENT_YAML, TWO_COMPONENT_EVALUATION);
        final GradingJob job = job().withFrozenTool("java21-junit", FROZEN);
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog =
                GradingProfileFixtures.catalog(GradingProfileFixtures.JAVA21_DEFAULT);

        perComponentStep(catalog, 4).process(job);

        assertThat(writer.infraFailed).isEmpty();
        assertThat(writer.dispatched).hasSize(1);
        assertThat(writer.dispatched.get(0).componentToolSnapshots()).isEmpty();
    }

    @Test
    void aPerComponentJobCarriesItsRunBudgetToTheDispatch() {
        testsTarballWithEvaluation(TWO_COMPONENT_YAML, TWO_COMPONENT_EVALUATION);
        final GradingJob job = jobWithStacks(Map.of("api-a", "spring-boot")).withFrozenTool("java21-junit", FROZEN);
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog = GradingProfileFixtures.catalog(
                GradingProfileFixtures.JAVA21_DEFAULT, GradingProfileFixtures.JAVA_SPRING);

        perComponentStep(catalog, 4).process(job);

        // api-a runs under the spring profile (60s) and web-ui under the job's own (120s), 30s of allowance each.
        assertThat(pipeline.runBudgets()).containsExactly((60 + 30) + (120 + 30));
    }

    @Test
    void aPerComponentJobWithNoComponentOwnStackCarriesTheJobProfileBudget() {
        testsTarballWithEvaluation(TWO_COMPONENT_YAML, TWO_COMPONENT_EVALUATION);
        final GradingJob job = job().withFrozenTool("java21-junit", FROZEN);
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog =
                GradingProfileFixtures.catalog(GradingProfileFixtures.JAVA21_DEFAULT);

        perComponentStep(catalog, 4).process(job);

        assertThat(pipeline.runBudgets()).containsExactly(2 * (120 + 30));
    }

    @Test
    void aCompositionJobThatStaysOnV2CarriesNoRunBudget() {
        final String evaluationWithoutSourceRoots = "{\"composition_version\": 2, "
                + "\"selected_components\": [\"api-a\", \"web-ui\"], "
                + "\"components\": [{\"component_id\": \"api-a\", \"hidden_tests\": []}, "
                + "{\"component_id\": \"web-ui\", \"hidden_tests\": []}]}";
        testsTarballWithEvaluation(TWO_COMPONENT_YAML, evaluationWithoutSourceRoots);
        final GradingJob job = job().withFrozenTool("java21-junit", FROZEN);
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog =
                GradingProfileFixtures.catalog(GradingProfileFixtures.JAVA21_DEFAULT);

        perComponentStep(catalog, 4).process(job);

        assertThat(writer.dispatched).hasSize(1);
        assertThat(pipeline.runBudgets()).containsExactly((Integer) null);
    }

    @Test
    void aJobWithoutACompositionCarriesNoRunBudget() {
        final GradingJob job = job();

        step.process(job);

        assertThat(writer.dispatched).hasSize(1);
        assertThat(pipeline.runBudgets()).containsExactly((Integer) null);
    }

    @Test
    void aPerComponentJobFailsInfraWhenAComponentsStackProfileIsNotInTheCatalog() {
        testsTarballWithEvaluation(TWO_COMPONENT_YAML, TWO_COMPONENT_EVALUATION);
        final GradingJob job = jobWithStacks(Map.of("api-a", "spring-boot")).withFrozenTool("java21-junit", FROZEN);
        // The catalog knows the job's own profile but not java21-spring, the stack's grading_profile.
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog =
                GradingProfileFixtures.catalog(GradingProfileFixtures.JAVA21_DEFAULT);

        perComponentStep(catalog, 4).process(job);

        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(writer.dispatched).isEmpty();
    }

    @Test
    void aPerComponentJobWithNoFrozenSnapshotFailsInfraInsteadOfGuessingAKind() {
        testsTarballWithEvaluation(TWO_COMPONENT_YAML, TWO_COMPONENT_EVALUATION);
        // No withFrozenTool: a legacy row with no snapshot, which this new path refuses rather than guess a kind.
        final GradingJob job = jobWithStacks(Map.of("api-a", "spring-boot"));
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog = GradingProfileFixtures.catalog(
                GradingProfileFixtures.JAVA21_DEFAULT, GradingProfileFixtures.JAVA_SPRING);

        perComponentStep(catalog, 4).process(job);

        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(writer.dispatched).isEmpty();
    }

    @Test
    void aPerComponentJobFailsInfraWhenSuiteSelectorSyntaxDoesNotMatchComponentRuntime() {
        final String mixedWrong = """
                schemaVersion: 1
                profile: node22-vitest
                image: runner-node22-vitest@sha256:5896a2f441065c71d6006f1d2348507567794bfa
                suites:
                  - id: basicos
                    name: "Basicos"
                    points: 50
                    select: { classes: ["ej4.BasicTest"] }
                    scoring: proportional
                  - id: extra
                    name: "Extra"
                    points: 50
                    select: { classes: ["ej4.ExtraTest"] }
                    scoring: proportional
                suite_to_component:
                  basicos: api-a
                  extra: web-ui
                """;
        testsTarballWithEvaluation(mixedWrong, TWO_COMPONENT_EVALUATION);
        final ToolSnapshot frozenVitest = ToolSnapshot.of(GradingProfileFixtures.NODE22_VITEST);
        final GradingJob job = jobWithStacks(Map.of("api-a", "spring-boot"))
                .withFrozenTool("node22-vitest", frozenVitest);
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog = GradingProfileFixtures.catalog(
                GradingProfileFixtures.JAVA21_DEFAULT, GradingProfileFixtures.JAVA_SPRING,
                GradingProfileFixtures.NODE22_VITEST);

        perComponentStep(catalog, 4).process(job);

        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(writer.dispatched).isEmpty();
    }

    @Test
    void aPerComponentJobWithMatchingPerComponentSelectorSyntaxesDispatchesNormally() {
        final String mixedMatching = """
                schemaVersion: 1
                profile: node22-vitest
                image: runner-node22-vitest@sha256:5896a2f441065c71d6006f1d2348507567794bfa
                suites:
                  - id: basicos
                    name: "Basicos"
                    points: 50
                    select: { classes: ["ej4.BasicTest"] }
                    scoring: proportional
                  - id: extra
                    name: "Extra"
                    points: 50
                    select: { classes: ["math.test.js"] }
                    scoring: proportional
                suite_to_component:
                  basicos: api-a
                  extra: web-ui
                """;
        testsTarballWithEvaluation(mixedMatching, TWO_COMPONENT_EVALUATION);
        final ToolSnapshot frozenVitest = ToolSnapshot.of(GradingProfileFixtures.NODE22_VITEST);
        final GradingJob job = jobWithStacks(Map.of("api-a", "spring-boot"))
                .withFrozenTool("node22-vitest", frozenVitest);
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog = GradingProfileFixtures.catalog(
                GradingProfileFixtures.JAVA21_DEFAULT, GradingProfileFixtures.JAVA_SPRING,
                GradingProfileFixtures.NODE22_VITEST);

        perComponentStep(catalog, 4).process(job);

        assertThat(writer.infraFailed).isEmpty();
        assertThat(writer.dispatched).hasSize(1);
    }

    @Test
    void compositionJobFallingBackToV2DoesNotEnforceStrictPerComponentSelectorSyntax() {
        final String mixedWrongForVitest = """
                schemaVersion: 1
                profile: node22-vitest
                image: runner-node22-vitest@sha256:5896a2f441065c71d6006f1d2348507567794bfa
                suites:
                  - id: basicos
                    name: "Basicos"
                    points: 50
                    select: { classes: ["ej4.BasicTest"] }
                    scoring: proportional
                  - id: extra
                    name: "Extra"
                    points: 50
                    select: { classes: ["ej4.ExtraTest"] }
                    scoring: proportional
                suite_to_component:
                  basicos: api-a
                  extra: web-ui
                """;
        final String evaluationWithoutSourceRoots = "{\"composition_version\": 2, "
                + "\"selected_components\": [\"api-a\", \"web-ui\"], "
                + "\"components\": [{\"component_id\": \"api-a\", \"hidden_tests\": []}, "
                + "{\"component_id\": \"web-ui\", \"hidden_tests\": []}]}";
        testsTarballWithEvaluation(mixedWrongForVitest, evaluationWithoutSourceRoots);
        final ToolSnapshot frozenVitest = ToolSnapshot.of(GradingProfileFixtures.NODE22_VITEST);
        final GradingJob job = jobWithStacks(Map.of("api-a", "spring-boot"))
                .withFrozenTool("node22-vitest", frozenVitest);
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog = GradingProfileFixtures.catalog(
                GradingProfileFixtures.JAVA21_DEFAULT, GradingProfileFixtures.JAVA_SPRING,
                GradingProfileFixtures.NODE22_VITEST);

        perComponentStep(catalog, 4).process(job);

        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(writer.infraFailed).containsExactly(job.getJobId());
        assertThat(writer.dispatched).isEmpty();
    }

    // A v2 job whose web stack belongs to another profile can never be claimed (BuildGradingManifest.runnerKindOf
    // refuses it with ManifestUnavailableException), so it is refused here, before dispatch, as with the
    // per-component flag off.
    @Test
    void compositionJobFallingBackToV2WithAForeignProfileStackIsRefusedBeforeDispatch() {
        testsTarballWithEvaluation(V2_VITEST_YAML, V2_EVALUATION);
        final GradingJob job = jobWithStacks(Map.of("api-a", "spring-boot"))
                .withFrozenTool("node22-vitest", ToolSnapshot.of(GradingProfileFixtures.NODE22_VITEST));
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog = GradingProfileFixtures.catalog(
                GradingProfileFixtures.JAVA21_DEFAULT, GradingProfileFixtures.JAVA_SPRING,
                GradingProfileFixtures.NODE22_VITEST);

        perComponentStep(catalog, 4).process(job);

        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(writer.infraFailed).containsExactly(job.getJobId());
        assertThat(writer.dispatched).isEmpty();
        assertThat(pipeline.runsLaunched()).isZero();
    }

    @Test
    void aV2CompositionIsRefusedForAForeignProfileStackExactlyAsWithPerComponentOff() {
        testsTarballWithEvaluation(TWO_COMPONENT_YAML, V2_EVALUATION);
        final GradingJob withBoth = jobWithStacks(Map.of("api-a", "spring-boot"))
                .withFrozenTool("java21-junit", FROZEN);
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog = GradingProfileFixtures.catalog(
                GradingProfileFixtures.JAVA21_DEFAULT, GradingProfileFixtures.JAVA_SPRING);
        perComponentStep(catalog, 4).process(withBoth);
        final GradingJob flagOff = jobWithStacks(Map.of("api-a", "spring-boot"))
                .withFrozenTool("java21-junit", FROZEN);
        compositionStep(true).process(flagOff);

        assertThat(flagOff.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(withBoth.getState()).isEqualTo(flagOff.getState());
        assertThat(withBoth.getFailureCause()).isEqualTo(flagOff.getFailureCause());
        assertThat(withBoth.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(writer.dispatched).isEmpty();
        assertThat(pipeline.runsLaunched()).isZero();
    }

    // One component declares a source_root and the other does not: the job stays on v2, whose single container
    // cannot pick a folder, so it is refused before dispatch instead of failing later at claim.
    @Test
    void aV2CompositionWithDivergingSourceRootsEndsInvalidGradingConfigWithoutDispatch() {
        final String divergingEvaluation = "{\"composition_version\": 2, "
                + "\"selected_components\": [\"api-a\", \"web-ui\"], "
                + "\"components\": [{\"component_id\": \"api-a\", \"source_root\": \"backend/api-a\", "
                + "\"hidden_tests\": []}, {\"component_id\": \"web-ui\", \"hidden_tests\": []}]}";
        testsTarballWithEvaluation(TWO_COMPONENT_YAML, divergingEvaluation);
        final GradingJob job = job().withFrozenTool("java21-junit", FROZEN);
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog =
                GradingProfileFixtures.catalog(GradingProfileFixtures.JAVA21_DEFAULT);

        perComponentStep(catalog, 4).process(job);

        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(writer.dispatched).isEmpty();
        assertThat(pipeline.runsLaunched()).isZero();
    }

    @Test
    void aValidV2CompositionWithMoreComponentsThanTheV3CapIsNotRefusedByTheCap() {
        testsTarballWithEvaluation(TWO_COMPONENT_YAML, V2_EVALUATION);
        final GradingJob job = job().withFrozenTool("java21-junit", FROZEN);
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog =
                GradingProfileFixtures.catalog(GradingProfileFixtures.JAVA21_DEFAULT);

        perComponentStep(catalog, 1).process(job);

        assertThat(writer.infraFailed).isEmpty();
        assertThat(job.getState()).isNotEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(writer.dispatched).hasSize(1);
        assertThat(pipeline.runsLaunched()).isEqualTo(1);
        assertThat(pipeline.runBudgets()).containsExactly((Integer) null);
    }

    @Test
    void dryRunJobStillRetriesATransientDownloadError() {
        github.transientFor = "org/source";
        final GradingJob job = dryRunJob(VALID_YAML, 0);

        step.process(job);

        assertThat(writer.increments).isEqualTo(1);
        assertThat(writer.infraFailed).isEmpty();
        assertThat(job.getState()).isEqualTo(GradingJobState.PENDING);
    }

    private static final ToolSnapshot FROZEN = new ToolSnapshot(GradingProfileFixtures.TEST_IMAGE, "1.2.2",
            new BigDecimal("2.00"), 512, 120, 1024, 120, 1024);

    private static final String YAML_WITH_LIMITS = VALID_YAML.replace("suites:",
            "limits: { timeoutSec: 100, memoryMb: 512 }\nsuites:");

    // A step whose live catalog the test can change after the job was "accepted".
    private PendingJobStep stepOver(final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog) {
        final RetryPolicy retry = new RetryPolicy(new RetryConfig(MAX_ATTEMPTS, Duration.ofSeconds(1),
                Duration.ofSeconds(30), 2));
        return new PendingJobStep(new TarballDownloader(github), GradingProfileFixtures.parser(catalog), router,
                resolver, new JobOutcomePorts(writer, downloadFailures), new JobRetryPolicies(retry, retry),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static GradingProfileFixtures.InMemoryGradingProfileCatalog catalogWithMaxTimeout(final int max,
                                                                                              final boolean active) {
        final GradingProfile base = GradingProfileFixtures.JAVA21_DEFAULT;
        return GradingProfileFixtures.catalog(GradingProfileFixtures.withoutMinimums(base.id(), base.displayName(), active,
                base.image(), null, null, base.cpus(), base.pids(), Math.min(base.defaultTimeoutSec(), max),
                base.defaultMemoryMb(), max, base.maxMemoryMb(), List.of(Math.min(base.defaultTimeoutSec(), max)),
                base.memoryOptionsMb(), base.cardTypes(), null));
    }

    private static GradingJob snapshotted(final ToolSnapshot snapshot) {
        return jobWithTestsPath("tests/generated").withFrozenTool("java21-junit", snapshot);
    }

    private static GradingJob withUnreadableSnapshot(final GradingJob job) {
        return job.withProfileId("java21-junit").withLazyFrozenTool(() -> {
            throw new ToolSnapshotUnreadableException("grading_job.tool_snapshot is unreadable: missing max_timeout_sec");
        });
    }

    @Test
    void aJobWithAnUnreadableSnapshotFailsTerminallyAndDispatchesNothing() {
        final GradingJob bad = withUnreadableSnapshot(job());

        step.process(bad);

        assertThat(bad.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(writer.infraFailed).containsExactly(7L);
        assertThat(writer.dispatched).isEmpty();
    }

    @Test
    void aJobWithAnUnreadableSnapshotDoesNotStopTheNextJobFromDispatching() {
        final GradingJob bad = withUnreadableSnapshot(job());
        final GradingJob good = snapshotted(FROZEN);

        step.process(bad);
        step.process(good);

        assertThat(writer.infraFailed).containsExactly(7L);
        assertThat(writer.dispatched).hasSize(1);
        assertThat(good.getState()).isEqualTo(GradingJobState.DISPATCHED);
    }

    @Test
    void aSnapshottedJobStillDispatchesAfterTheCatalogLowersItsMaximum() {
        testsTarballWith(YAML_WITH_LIMITS);

        stepOver(catalogWithMaxTimeout(30, true)).process(snapshotted(FROZEN));

        assertThat(writer.infraFailed).isEmpty();
        assertThat(writer.dispatched).hasSize(1);
        assertThat(writer.dispatched.get(0).gradingConfigJson()).contains("\"timeoutSec\":100");
    }

    @Test
    void aSnapshottedJobStillDispatchesAfterItsProfileIsDeactivated() {
        stepOver(catalogWithMaxTimeout(120, false)).process(snapshotted(FROZEN));

        assertThat(writer.infraFailed).isEmpty();
        assertThat(writer.dispatched).hasSize(1);
    }

    @Test
    void aSnapshottedJobStillDispatchesAfterItsProfileIsRemoved() {
        stepOver(GradingProfileFixtures.catalog(new GradingProfile[0])).process(snapshotted(FROZEN));

        assertThat(writer.infraFailed).isEmpty();
        assertThat(writer.dispatched).hasSize(1);
    }

    @Test
    void aSnapshottedJobWhoseYmlExceedsTheFrozenMaximumIsRejected() {
        testsTarballWith(YAML_WITH_LIMITS);
        final ToolSnapshot tight = new ToolSnapshot(FROZEN.image(), "1.2.2", FROZEN.cpus(), FROZEN.pids(),
                60, 512, 90, 1024);
        final GradingJob job = snapshotted(tight);

        stepOver(GradingProfileFixtures.catalog()).process(job);

        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(writer.dispatched).isEmpty();
    }

    @Test
    void aSnapshottedJobWhoseYmlNamesAnotherProfileIsRejected() {
        testsTarballWith(VALID_YAML.replace("profile: java21-junit", "profile: java17-junit"));
        final GradingJob job = snapshotted(FROZEN);

        stepOver(GradingProfileFixtures.catalog()).process(job);

        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(writer.dispatched).isEmpty();
    }

    @Test
    void aLegacyJobWithoutSnapshotStillValidatesAgainstTheLiveCatalog() {
        testsTarballWith(YAML_WITH_LIMITS);
        final GradingJob job = jobWithTestsPath("tests/generated");

        stepOver(catalogWithMaxTimeout(30, true)).process(job);

        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(writer.dispatched).isEmpty();
    }

    @Test
    void aSnapshottedDryRunDispatchesItsDraftAfterTheCatalogLowersItsMaximum() {
        final GradingJob job = dryRunJob(YAML_WITH_LIMITS, 0).withFrozenTool("java21-junit", FROZEN);

        stepOver(catalogWithMaxTimeout(30, true)).process(job);

        assertThat(writer.dispatched).hasSize(1);
    }

    @Test
    void realJobStillReadsTheGradingYmlFromTheTarball() {
        testsTarballWith(VALID_YAML.replace("id: basicos", "id: delTarball"));

        step.process(job());

        assertThat(writer.dispatched).hasSize(1);
        assertThat(writer.dispatched.get(0).gradingConfigJson()).contains("\"id\":\"delTarball\"");
    }

    @Test
    void downloadsTheSourceAndTheTestsTarballs() {
        step.process(job());

        assertThat(github.fetched).containsExactly("org/source", "org/tests");
    }

    @Test
    void aRetryableDownloadLeavesTheJobPendingAndWritesNothing() {
        github.transientFor = "org/tests";
        final GradingJob job = job();

        step.process(job);

        assertThat(writer.infraFailed).isEmpty();
        assertThat(job.getState()).isEqualTo(GradingJobState.PENDING);
    }

    @Test
    void aRetryableDownloadWithAttemptsLeftCountsOneAttemptAndStaysPending() {
        github.transientFor = "org/source";
        final GradingJob job = jobWithRetryCount(MAX_ATTEMPTS - 1);

        step.process(job);

        assertThat(writer.increments).isEqualTo(1);
        assertThat(writer.infraFailed).isEmpty();
        assertThat(job.getState()).isEqualTo(GradingJobState.PENDING);
    }

    @Test
    void aRetryableDownloadWithNoAttemptsLeftMarksInfraFailedAndAnnouncesIt() {
        github.transientFor = "org/source";
        final GradingJob job = jobWithRetryCount(MAX_ATTEMPTS);

        step.process(job);

        assertThat(writer.increments).isZero();
        assertThat(writer.infraFailed).containsExactly(7L);
        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.DOWNLOAD_FAILED);
    }

    @Test
    void aRetryableTestsDownloadIsCountedToo() {
        github.transientFor = "org/tests";

        step.process(jobWithRetryCount(0));

        assertThat(writer.increments).isEqualTo(1);
    }

    @Test
    void losingTheIncrementRaceIsNotAnError() {
        github.transientFor = "org/source";
        writer.wonTheIncrement = false;

        step.process(jobWithRetryCount(0));

        assertThat(writer.infraFailed).isEmpty();
    }

    @Test
    void aRejectedSourceDownloadMarksInfraFailedWithoutFetchingTheTests() {
        github.permanentFor = "org/source";
        final GradingJob job = job();

        step.process(job);

        assertThat(writer.infraFailed).containsExactly(7L);
        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.DOWNLOAD_REJECTED);
        assertThat(job.getCompletedAt()).isEqualTo(NOW);
        assertThat(github.fetched).containsExactly("org/source");
    }

    @Test
    void aRejectedDownloadPersistsTheLoggedReasonAsTheFailureDetail() {
        github.permanentFor = "org/source";
        final GradingJob job = job();

        step.process(job);

        assertThat(job.getFailureDetail()).startsWith("download rejected: ").contains("gone");
        assertThat(job.getFailureDetail().length()).isLessThanOrEqualTo(500);
    }

    @Test
    void aRejectedTestsDownloadMarksInfraFailed() {
        github.permanentFor = "org/tests";
        final GradingJob job = job();

        step.process(job);

        assertThat(writer.infraFailed).containsExactly(7L);
        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.DOWNLOAD_REJECTED);
    }

    @Test
    void aRejectedSourceDownloadRecordsOneDownloadFailure() {
        github.permanentFor = "org/source";

        step.process(job());

        assertThat(downloadFailures.recorded).isEqualTo(1);
    }

    @Test
    void aRejectedTestsDownloadRecordsOneDownloadFailure() {
        github.permanentFor = "org/tests";

        step.process(job());

        assertThat(downloadFailures.recorded).isEqualTo(1);
    }

    @Test
    void exhaustedDownloadRetriesRecordOneDownloadFailure() {
        github.transientFor = "org/source";

        step.process(jobWithRetryCount(MAX_ATTEMPTS));

        assertThat(downloadFailures.recorded).isEqualTo(1);
    }

    @Test
    void aRetryableDownloadWithAttemptsLeftRecordsNoDownloadFailure() {
        github.transientFor = "org/source";

        step.process(jobWithRetryCount(0));

        assertThat(downloadFailures.recorded).isZero();
    }

    @Test
    void aDownloadFailureWhoseInfraFailedWriteIsLostIsNotRecorded() {
        writer.wonTheInfraFailedWrite = false;
        github.permanentFor = "org/source";
        step.process(job());
        github.permanentFor = null;
        github.transientFor = "org/source";
        step.process(jobWithRetryCount(MAX_ATTEMPTS));

        assertThat(writer.infraFailed).hasSize(2);
        assertThat(downloadFailures.recorded).isZero();
    }

    @Test
    void failuresAfterTheDownloadRecordNoDownloadFailure() {
        testsTarballWith("schemaVersion: 99\n");
        step.process(job());
        testsTarballWith(VALID_YAML);
        pipeline.setMode(FakeGradingPipeline.Mode.PERMANENT_FAILURE);
        step.process(job());

        assertThat(writer.infraFailed).hasSize(2);
        assertThat(downloadFailures.recorded).isZero();
    }

    @Test
    void aValidGradingYmlDoesNotFailTheJob() {
        testsTarballWith(VALID_YAML);

        step.process(job());

        assertThat(writer.infraFailed).isEmpty();
    }

    @Test
    void aGradingYmlWithNonPositivePointsMarksInfraFailed() {
        testsTarballWith(VALID_YAML.replace("points: 100", "points: 0"));
        final GradingJob job = job();

        step.process(job);

        assertThat(writer.infraFailed).containsExactly(7L);
        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(pipeline.runsLaunched()).isZero();
    }

    @Test
    void aTestsPathWithATrailingSlashStillFindsTheGradingYml() {
        testsTarballWith(VALID_YAML);
        final GradingJob job = jobWithTestsPath("tests/generated/");

        step.process(job);

        assertThat(job.getState()).isEqualTo(GradingJobState.DISPATCHED);
    }

    @Test
    void aTestsTarballWithoutTheGradingYmlMarksInfraFailed() {
        testsTarballWith("x: 1");
        final GradingJob job = GradingJob.pending(7L, UUID.randomUUID(), new GradingInputs(
                new RepoRef("org/source", SHA), new RepoRef("org/tests", SHA), "missing.yml"));

        step.process(job);

        assertThat(writer.infraFailed).containsExactly(7L);
        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
    }

    @Test
    void anInvalidGradingYmlMarksInfraFailed() {
        testsTarballWith("schemaVersion: 99\n");
        final GradingJob job = job();

        step.process(job);

        assertThat(writer.infraFailed).containsExactly(7L);
        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
    }

    @Test
    void aTestsTarballThatIsNotATarGzMarksInfraFailed() {
        github.testsTarball = "junk".getBytes(StandardCharsets.UTF_8);
        final GradingJob job = job();

        step.process(job);

        assertThat(writer.infraFailed).containsExactly(7L);
        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.INVALID_GRADING_CONFIG);
    }

    @Test
    void aValidJobIsDispatchedExactlyOnceAndMarkedDispatched() {
        final GradingJob job = job();

        step.process(job);

        assertThat(pipeline.runsLaunched()).isEqualTo(1);
        assertThat(job.getState()).isEqualTo(GradingJobState.DISPATCHED);
        assertThat(job.getDispatchedAt()).isEqualTo(NOW);
    }

    @Test
    void theWriterReceivesTheTarballsTheConfigAndTheReceipt() {
        step.process(job());

        assertThat(writer.dispatched).hasSize(1);
        final DispatchRecord record = writer.dispatched.get(0);
        assertThat(record.sourceTarball()).isEqualTo("tarball:org/source".getBytes(StandardCharsets.UTF_8));
        assertThat(record.testsTarball()).isEqualTo(github.testsTarball);
        assertThat(record.gradingConfigJson()).contains("\"profile\":\"java21-junit\"");
        assertThat(record.pipelineTargetId()).isEqualTo(1L);
        assertThat(record.workflowRunId()).isEqualTo("fake-run-1");
    }

    @Test
    void theRecordCarriesTheTargetId() {
        step.process(job());

        assertThat(writer.dispatched).hasSize(1);
        assertThat(writer.dispatched.get(0).pipelineTargetId()).isEqualTo(1L);
    }

    @Test
    void aTransientDispatchFailureLeavesTheJobPending() {
        pipeline.setMode(FakeGradingPipeline.Mode.TRANSIENT_FAILURE);
        final GradingJob job = job();

        step.process(job);

        assertThat(job.getState()).isEqualTo(GradingJobState.PENDING);
        assertThat(writer.dispatched).isEmpty();
        assertThat(writer.infraFailed).isEmpty();
    }

    @Test
    void aTransientDispatchFailureWithAttemptsLeftCountsOneDispatchAttemptAndParksTheJob() {
        pipeline.setMode(FakeGradingPipeline.Mode.TRANSIENT_FAILURE);
        final GradingJob job = jobWithCounters(0, MAX_ATTEMPTS - 1);

        step.process(job);

        assertThat(writer.dispatchIncrements).isEqualTo(1);
        assertThat(writer.dispatchWaits).containsExactly(Duration.ofSeconds(4));
        assertThat(writer.increments).isZero();
        assertThat(writer.infraFailed).isEmpty();
        assertThat(job.getState()).isEqualTo(GradingJobState.PENDING);
    }

    @Test
    void aTransientDispatchFailureHonorsRetryAfter() {
        pipeline.setMode(FakeGradingPipeline.Mode.TRANSIENT_FAILURE);
        pipeline.setRetryAfterSeconds(15L);
        final GradingJob job = jobWithCounters(0, MAX_ATTEMPTS - 1);

        step.process(job);

        assertThat(writer.dispatchWaits).containsExactly(Duration.ofSeconds(15));
        assertThat(job.getState()).isEqualTo(GradingJobState.PENDING);
    }

    @Test
    void aTransientDispatchFailureWithNoAttemptsLeftMarksInfraFailed() {
        pipeline.setMode(FakeGradingPipeline.Mode.TRANSIENT_FAILURE);
        final GradingJob job = jobWithCounters(0, MAX_ATTEMPTS);
        final Logger logger = (Logger) LoggerFactory.getLogger(PendingJobStep.class);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            step.process(job);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(writer.dispatchIncrements).isZero();
        assertThat(writer.infraFailed).containsExactly(7L);
        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).startsWith("Job 7 ").endsWith(
                    "dispatch retries exhausted: max attempts reached: " + MAX_ATTEMPTS + " (fake transient failure)");
        });
    }

    @Test
    void aDispatchStillInProgressIsNotCountedAndKeepsTheJobPending() {
        pipeline.setMode(FakeGradingPipeline.Mode.IN_PROGRESS);
        final GradingJob job = jobWithCounters(0, MAX_ATTEMPTS);

        step.process(job);

        assertThat(writer.dispatchIncrements).isZero();
        assertThat(writer.increments).isZero();
        assertThat(writer.parks).isEqualTo(1);
        assertThat(writer.parkWaits).containsExactly(Duration.ofSeconds(5));
        assertThat(writer.infraFailed).isEmpty();
        assertThat(job.getState()).isEqualTo(GradingJobState.PENDING);
    }

    @Test
    void aKnownLeaseWaitReachesTheParkingWriteWithoutSpendingAttempts() {
        pipeline.setMode(FakeGradingPipeline.Mode.IN_PROGRESS);
        pipeline.setInProgressWait(Duration.ofSeconds(7));
        final GradingJob job = jobWithCounters(0, MAX_ATTEMPTS);

        step.process(job);

        assertThat(writer.parkWaits).containsExactly(Duration.ofSeconds(7));
        assertThat(writer.dispatchIncrements).isZero();
        assertThat(writer.increments).isZero();
        assertThat(job.getState()).isEqualTo(GradingJobState.PENDING);
    }

    @Test
    void transientFailureFollowedByActiveLeaseParksWithoutSpendingRetryAndRecoversAfterExpiration() {
        pipeline.setMode(FakeGradingPipeline.Mode.TRANSIENT_FAILURE);
        final GradingJob job = jobWithCounters(0, 0);

        // 1. Initial attempt fails transiently: attempt is counted and job parked for 1s.
        step.process(job);
        assertThat(writer.dispatchIncrements).isEqualTo(1);
        assertThat(writer.dispatchWaits).containsExactly(Duration.ofSeconds(1));
        assertThat(writer.parks).isZero();
        assertThat(job.getState()).isEqualTo(GradingJobState.PENDING);

        // 2. Next attempt finds lease still in flight: no attempt counted, job parked for lease wait.
        pipeline.setMode(FakeGradingPipeline.Mode.IN_PROGRESS);
        final GradingJob jobAfterWait = jobWithCounters(0, 1);
        step.process(jobAfterWait);
        assertThat(writer.dispatchIncrements).isEqualTo(1);
        assertThat(writer.parks).isEqualTo(1);
        assertThat(writer.parkWaits).containsExactly(Duration.ofSeconds(5));
        assertThat(jobAfterWait.getState()).isEqualTo(GradingJobState.PENDING);

        // 3. After lease expires, dispatch succeeds: run receipt recorded.
        pipeline.setMode(FakeGradingPipeline.Mode.SUCCESS);
        final GradingJob jobAfterLeaseExpired = jobWithCounters(0, 1);
        step.process(jobAfterLeaseExpired);
        assertThat(writer.dispatched).hasSize(1);
        assertThat(jobAfterLeaseExpired.getState()).isEqualTo(GradingJobState.DISPATCHED);
    }

    @Test
    void spentDownloadAttemptsDoNotLimitTheDispatchAttempts() {
        pipeline.setMode(FakeGradingPipeline.Mode.TRANSIENT_FAILURE);
        final GradingJob job = jobWithCounters(MAX_ATTEMPTS, 0);

        step.process(job);

        assertThat(writer.dispatchIncrements).isEqualTo(1);
        assertThat(writer.dispatchWaits).containsExactly(Duration.ofSeconds(1));
        assertThat(writer.infraFailed).isEmpty();
    }

    @Test
    void spentDispatchAttemptsDoNotLimitTheDownloadAttempts() {
        github.transientFor = "org/source";
        final GradingJob job = jobWithCounters(0, MAX_ATTEMPTS);

        step.process(job);

        assertThat(writer.increments).isEqualTo(1);
        assertThat(writer.waits).containsExactly(Duration.ofSeconds(1));
        assertThat(writer.dispatchIncrements).isZero();
        assertThat(writer.infraFailed).isEmpty();
    }

    @Test
    void aPermanentDispatchFailureMarksInfraFailed() {
        pipeline.setMode(FakeGradingPipeline.Mode.PERMANENT_FAILURE);
        final GradingJob job = job();

        step.process(job);

        assertThat(writer.infraFailed).containsExactly(7L);
        assertThat(writer.dispatched).isEmpty();
        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(job.getFailureCause()).isEqualTo(FailureCause.DOWNLOAD_REJECTED);
    }

    @Test
    void losingTheWriteRaceIsNotAnError() {
        writer.wonTheWrite = false;

        step.process(job());

        assertThat(writer.dispatched).hasSize(1);
    }

    @Test
    void losingTheWriteRaceAfterDispatchLogsAnErrorWithTheRunIdAndTheJobId() {
        writer.wonTheWrite = false;
        final Logger logger = (Logger) LoggerFactory.getLogger(PendingJobStep.class);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            step.process(job());
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getFormattedMessage()).contains("fake-run-1").contains("7");
        });
    }

    @Test
    void parksTheJobWithoutCountingAnAttemptWhenNoTargetIsAvailable() {
        org.mockito.Mockito.when(resolver.resolve(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any()))
                .thenThrow(new NoPipelineTargetAvailableException("no default target"));
        final GradingJob pendingJob = job().withCreatedAt(NOW.minusSeconds(60));
        final Logger logger = (Logger) LoggerFactory.getLogger(PendingJobStep.class);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            step.process(pendingJob);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(pendingJob.getState()).isEqualTo(GradingJobState.PENDING);
        assertThat(writer.parkWaits).containsExactly(Duration.ofMinutes(1));
        assertThat(github.fetched).isEmpty();
        assertThat(writer.increments).isZero();
        assertThat(writer.dispatchIncrements).isZero();
        assertThat(writer.infraFailed).isEmpty();
        assertThat(writer.dispatched).isEmpty();
        assertThat(pipeline.runsLaunched()).isZero();
        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("parked").contains("7");
        });
    }

    @Test
    void failsTheJobAsInfraWhenItWaitedTooLongWithoutATarget() {
        org.mockito.Mockito.when(resolver.resolve(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any()))
                .thenThrow(new NoPipelineTargetAvailableException("no default target"));
        final GradingJob pendingJob = job().withCreatedAt(NOW.minus(Duration.ofHours(1)));
        final Logger logger = (Logger) LoggerFactory.getLogger(PendingJobStep.class);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            step.process(pendingJob);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(pendingJob.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
        assertThat(writer.infraFailed).containsExactly(7L);
        assertThat(writer.parkWaits).isEmpty();
        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("abandoned").contains("jobId=7")
                    .contains("executionId=").contains("challenge=").contains("age=PT1H");
        });
    }

    @Test
    void parksTheJobWhenItsAgeIsUnknown() {
        org.mockito.Mockito.when(resolver.resolve(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any()))
                .thenThrow(new NoPipelineTargetAvailableException("no default target"));

        step.process(job());

        assertThat(writer.parkWaits).hasSize(1);
        assertThat(writer.infraFailed).isEmpty();
    }

    @Test
    void aRedispatchedJobResolvesTheTargetOfTheOtherKind() {
        final TargetOption other =
                new TargetOption(1L, "other", PipelineTargetKind.GITHUB_ACTIONS,
                        false, true);
        org.mockito.Mockito.doReturn(other).when(resolver).resolveOtherKind(7L);
        final GradingJob redispatched = job();
        redispatched.markRedispatched();

        step.process(redispatched);

        org.mockito.Mockito.verify(resolver).resolveOtherKind(7L);
        org.mockito.Mockito.verify(resolver, org.mockito.Mockito.never()).resolve(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any());
    }

    private static GradingJob jobWithRedispatches(final int dispatchRetryCount, final int redispatches) {
        return GradingJob.pending(7L, UUID.randomUUID(), new GradingInputs(
                new RepoRef("org/source", SHA), new RepoRef("org/tests", SHA), "tests/generated"),
                new ar.edu.utn.frc.tup.p4.grading.domain.JobAttempts(0, dispatchRetryCount, redispatches), null);
    }

    private void otherKindAvailable() {
        org.mockito.Mockito.doReturn(
                new TargetOption(2L, "jenkins", PipelineTargetKind.JENKINS,
                        false, true)).when(resolver).resolveOtherKind(7L);
    }

    @Test
    void exhaustedDispatchRetriesSwitchToTheOtherCiInsteadOfFailing() {
        pipeline.setMode(FakeGradingPipeline.Mode.TRANSIENT_FAILURE);
        otherKindAvailable();
        final GradingJob job = jobWithCounters(0, MAX_ATTEMPTS);

        step.process(job);

        assertThat(writer.redispatched).containsExactly(7L);
        assertThat(writer.infraFailed).isEmpty();
        assertThat(writer.dispatchIncrements).isZero();
        assertThat(job.getState()).isEqualTo(GradingJobState.PENDING);
        assertThat(job.getRedispatchCount()).isEqualTo(1);
    }

    @Test
    void theSwitchGivesTheOtherCiAFreshDispatchRetryBudget() {
        pipeline.setMode(FakeGradingPipeline.Mode.TRANSIENT_FAILURE);
        otherKindAvailable();
        final GradingJob job = jobWithCounters(0, MAX_ATTEMPTS);

        step.process(job);

        assertThat(job.getDispatchRetryCount()).isZero();
    }

    @Test
    void exhaustedDispatchRetriesAfterTheSwitchEndInfraFailed() {
        pipeline.setMode(FakeGradingPipeline.Mode.TRANSIENT_FAILURE);
        otherKindAvailable();
        final GradingJob job = jobWithRedispatches(MAX_ATTEMPTS, 1);

        step.process(job);

        assertThat(writer.redispatched).isEmpty();
        assertThat(writer.infraFailed).containsExactly(7L);
        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
    }

    @Test
    void exhaustedDispatchRetriesWithNoOtherKindEndInfraFailed() {
        pipeline.setMode(FakeGradingPipeline.Mode.TRANSIENT_FAILURE);
        final GradingJob job = jobWithCounters(0, MAX_ATTEMPTS);

        step.process(job);

        assertThat(writer.redispatched).isEmpty();
        assertThat(writer.infraFailed).containsExactly(7L);
        assertThat(job.getState()).isEqualTo(GradingJobState.INFRA_FAILED);
    }

    @Test
    void losingTheSwitchWriteDoesNotFailTheJob() {
        pipeline.setMode(FakeGradingPipeline.Mode.TRANSIENT_FAILURE);
        otherKindAvailable();
        writer.wonTheRedispatch = false;
        final GradingJob job = jobWithCounters(0, MAX_ATTEMPTS);

        step.process(job);

        assertThat(writer.redispatched).containsExactly(7L);
        assertThat(writer.infraFailed).isEmpty();
    }

    @Test
    void aRedispatchedJobStaysPendingWhenThereIsNoTargetOfTheOtherKind() {
        final GradingJob redispatched = job();
        redispatched.markRedispatched();

        step.process(redispatched);

        assertThat(redispatched.getState()).isEqualTo(GradingJobState.PENDING);
        assertThat(github.fetched).isEmpty();
        assertThat(writer.dispatched).isEmpty();
    }

    @Test
    void dispatchesThroughTheRouterWithTheResolvedTarget() {
        final PipelineTarget otherTarget = new PipelineTarget(42L, "other",
                PipelineTargetKind.GITHUB_ACTIONS, "org/other", "other.yml", "dev", null,
                "env:OTHER_TOKEN", null, null, true, true, null, null, "test");
        org.mockito.Mockito.when(resolver.resolve(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(new TargetOption(42L, "other", PipelineTargetKind.GITHUB_ACTIONS, true, true));
        org.mockito.Mockito.when(targets.findById(42L))
                .thenReturn(java.util.Optional.of(otherTarget));
        final GradingJob dispatchedJob = job();

        step.process(dispatchedJob);

        assertThat(dispatchedJob.getState()).isEqualTo(GradingJobState.DISPATCHED);
        assertThat(pipeline.dispatchedTargets()).containsExactly(42L);
        assertThat(writer.dispatched).hasSize(1);
        assertThat(writer.dispatched.get(0).pipelineTargetId()).isEqualTo(42L);
    }

    @Test
    void aGradingYmlWithVisibilityIsStoredAsIs() {
        testsTarballWith(VALID_YAML.replace("scoring: proportional",
                "scoring: proportional\n    visibility: score"));
        final GradingJob job = job();

        step.process(job);

        assertThat(writer.infraFailed).isEmpty();
        assertThat(writer.dispatched).hasSize(1);
        assertThat(writer.dispatched.get(0).gradingConfigJson()).contains("\"visibility\":\"score\"");
    }
    @Test
    void recordsDispatchAttemptOkWhenDispatchSucceeds() {
        final DispatchMetrics metrics = org.mockito.Mockito.mock(DispatchMetrics.class);
        final PendingJobStep customStep = new PendingJobStep(
                new TarballDownloader(github), GradingProfileFixtures.parser(), router, resolver,
                new JobOutcomePorts(writer, downloadFailures, metrics),
                new JobRetryPolicies(new RetryPolicy(new RetryConfig(MAX_ATTEMPTS, Duration.ofSeconds(1), Duration.ofSeconds(30), 2)), new RetryPolicy(new RetryConfig(MAX_ATTEMPTS, Duration.ofSeconds(1), Duration.ofSeconds(30), 2))),
                Clock.fixed(NOW, ZoneOffset.UTC));

        final GradingJob job = job();
        customStep.process(job);

        org.mockito.Mockito.verify(metrics).recordAttempt(PipelineTargetKind.GITHUB_ACTIONS, "ok");
    }

    @Test
    void recordsDispatchAttemptTransientOnTransientFailure() {
        final DispatchMetrics metrics = org.mockito.Mockito.mock(DispatchMetrics.class);
        pipeline.setMode(FakeGradingPipeline.Mode.TRANSIENT_FAILURE);
        final PendingJobStep customStep = new PendingJobStep(
                new TarballDownloader(github), GradingProfileFixtures.parser(), router, resolver,
                new JobOutcomePorts(writer, downloadFailures, metrics),
                new JobRetryPolicies(new RetryPolicy(new RetryConfig(MAX_ATTEMPTS, Duration.ofSeconds(1), Duration.ofSeconds(30), 2)), new RetryPolicy(new RetryConfig(MAX_ATTEMPTS, Duration.ofSeconds(1), Duration.ofSeconds(30), 2))),
                Clock.fixed(NOW, ZoneOffset.UTC));

        final GradingJob job = job();
        customStep.process(job);

        org.mockito.Mockito.verify(metrics).recordAttempt(PipelineTargetKind.GITHUB_ACTIONS, "transient");
    }

    @Test
    void recordsDispatchAttemptPermanentOnPermanentFailure() {
        final DispatchMetrics metrics = org.mockito.Mockito.mock(DispatchMetrics.class);
        pipeline.setMode(FakeGradingPipeline.Mode.PERMANENT_FAILURE);
        final PendingJobStep customStep = new PendingJobStep(
                new TarballDownloader(github), GradingProfileFixtures.parser(), router, resolver,
                new JobOutcomePorts(writer, downloadFailures, metrics),
                new JobRetryPolicies(new RetryPolicy(new RetryConfig(MAX_ATTEMPTS, Duration.ofSeconds(1), Duration.ofSeconds(30), 2)), new RetryPolicy(new RetryConfig(MAX_ATTEMPTS, Duration.ofSeconds(1), Duration.ofSeconds(30), 2))),
                Clock.fixed(NOW, ZoneOffset.UTC));

        final GradingJob job = job();
        customStep.process(job);

        org.mockito.Mockito.verify(metrics).recordAttempt(PipelineTargetKind.GITHUB_ACTIONS, "permanent");
    }

    @Test
    void recordsDispatchExhaustedWhenRetriesAreExhausted() {
        final DispatchMetrics metrics = org.mockito.Mockito.mock(DispatchMetrics.class);
        pipeline.setMode(FakeGradingPipeline.Mode.TRANSIENT_FAILURE);
        final PendingJobStep customStep = new PendingJobStep(
                new TarballDownloader(github), GradingProfileFixtures.parser(), router, resolver,
                new JobOutcomePorts(writer, downloadFailures, metrics),
                new JobRetryPolicies(new RetryPolicy(new RetryConfig(MAX_ATTEMPTS, Duration.ofSeconds(1), Duration.ofSeconds(30), 2)), new RetryPolicy(new RetryConfig(MAX_ATTEMPTS, Duration.ofSeconds(1), Duration.ofSeconds(30), 2))),
                Clock.fixed(NOW, ZoneOffset.UTC));

        final GradingJob job = jobWithCounters(0, MAX_ATTEMPTS);
        customStep.process(job);

        org.mockito.Mockito.verify(metrics).recordExhausted(PipelineTargetKind.GITHUB_ACTIONS);
    }

    @Test
    void recordsRedispatchWhenSwitchingToOtherCi() {
        final DispatchMetrics metrics = org.mockito.Mockito.mock(DispatchMetrics.class);
        pipeline.setMode(FakeGradingPipeline.Mode.TRANSIENT_FAILURE);
        otherKindAvailable();
        final PendingJobStep customStep = new PendingJobStep(
                new TarballDownloader(github), GradingProfileFixtures.parser(), router, resolver,
                new JobOutcomePorts(writer, downloadFailures, metrics),
                new JobRetryPolicies(new RetryPolicy(new RetryConfig(MAX_ATTEMPTS, Duration.ofSeconds(1), Duration.ofSeconds(30), 2)), new RetryPolicy(new RetryConfig(MAX_ATTEMPTS, Duration.ofSeconds(1), Duration.ofSeconds(30), 2))),
                Clock.fixed(NOW, ZoneOffset.UTC));

        final GradingJob job = jobWithCounters(0, MAX_ATTEMPTS);
        customStep.process(job);

        org.mockito.Mockito.verify(metrics).recordRedispatch(PipelineTargetKind.GITHUB_ACTIONS, PipelineTargetKind.JENKINS);
    }

    @Test
    void doesNotRecordRedispatchWhenTheSwitchWriteIsLost() {
        final DispatchMetrics metrics = org.mockito.Mockito.mock(DispatchMetrics.class);
        pipeline.setMode(FakeGradingPipeline.Mode.TRANSIENT_FAILURE);
        otherKindAvailable();
        writer.wonTheRedispatch = false;
        final PendingJobStep customStep = new PendingJobStep(
                new TarballDownloader(github), GradingProfileFixtures.parser(), router, resolver,
                new JobOutcomePorts(writer, downloadFailures, metrics),
                new JobRetryPolicies(new RetryPolicy(new RetryConfig(MAX_ATTEMPTS, Duration.ofSeconds(1), Duration.ofSeconds(30), 2)), new RetryPolicy(new RetryConfig(MAX_ATTEMPTS, Duration.ofSeconds(1), Duration.ofSeconds(30), 2))),
                Clock.fixed(NOW, ZoneOffset.UTC));

        final GradingJob job = jobWithCounters(0, MAX_ATTEMPTS);
        customStep.process(job);

        org.mockito.Mockito.verify(metrics, org.mockito.Mockito.never())
                .recordRedispatch(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }
}
