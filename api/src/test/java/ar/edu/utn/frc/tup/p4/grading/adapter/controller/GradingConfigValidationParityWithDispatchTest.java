package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.FakeGradingPipeline;
import ar.edu.utn.frc.tup.p4.grading.domain.DispatchRecord;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingParseException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingProfileLimitPolicy;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.usecase.PipelineRouter;
import ar.edu.utn.frc.tup.p4.grading.usecase.PipelineTargetResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.TargetOption;
import ar.edu.utn.frc.tup.p4.grading.usecase.PendingJobStep;
import ar.edu.utn.frc.tup.p4.grading.usecase.RetryConfig;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobOutcomePorts;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobRetryPolicies;
import ar.edu.utn.frc.tup.p4.grading.usecase.RetryPolicy;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloader;
import ar.edu.utn.frc.tup.p4.grading.usecase.TestTarballs;
import ar.edu.utn.frc.tup.p4.grading.usecase.ValidateGradingConfig;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The endpoint rejects a grading.yml if and only if the dispatch marks the job
 * INFRA_FAILED for it (HU-8.3-T2): both run with the same parser and policy.
 */
class GradingConfigValidationParityWithDispatchTest {

    private static final PipelineTarget TARGET = new PipelineTarget(1L, "default", PipelineTargetKind.GITHUB_ACTIONS,
            "org/tests", "workflow.yml", "main", null, "env:GITHUB_TOKEN", null, null, true, true, null, null, "test");

    private static final String SHA = "3f9a1c2e3f9a1c2e3f9a1c2e3f9a1c2e3f9a1c2e";

    private static final String VALID = """
            schemaVersion: 1
            profile: java21-junit
            limits:
              timeoutSec: 60
              memoryMb: 512
            suites:
              - id: basicos
                name: "Casos basicos"
                points: 40
                select: { classes: ["ej4.BasicTest"] }
                scoring: proportional
              - id: bordes
                name: "Casos borde"
                points: 60
                select: { classes: ["ej4.EdgeTest"] }
                scoring: all_or_nothing
            """;

    private final GradingProfileLimitPolicy policy = GradingProfileFixtures.policy();

    private final GradingConfigParser parser = GradingProfileFixtures.parser(policy);

    private final ValidateGradingConfig validate = new ValidateGradingConfig(parser, policy);

    static Stream<Arguments> drafts() {
        return Stream.of(
                Arguments.of("canonical", VALID),
                Arguments.of("without limits", VALID.replace("limits:\n  timeoutSec: 60\n  memoryMb: 512\n", "")),
                Arguments.of("with deprecated image", VALID.replace("profile: java21-junit\n",
                        "profile: java21-junit\nimage: runner@sha256:5896a2f441065c71d6006f1d2348507567794bfa\n")),
                Arguments.of("sum of 90", VALID.replace("points: 60", "points: 50")),
                Arguments.of("sum of 110", VALID.replace("points: 60", "points: 70")),
                Arguments.of("points of 0", VALID.replace("points: 40", "points: 0")),
                Arguments.of("yaml syntax error", "schemaVersion: 1\nsuites: [unclosed"),
                Arguments.of("unknown root key", VALID + "extra: true\n"),
                Arguments.of("missing schemaVersion", VALID.replace("schemaVersion: 1\n", "")),
                Arguments.of("schemaVersion 2", VALID.replace("schemaVersion: 1", "schemaVersion: 2")),
                Arguments.of("unknown profile", VALID.replace("profile: java21-junit", "profile: cobol-85")),
                Arguments.of("timeout over the profile cap", VALID.replace("timeoutSec: 60", "timeoutSec: 999")),
                Arguments.of("memory over the profile cap", VALID.replace("memoryMb: 512", "memoryMb: 99999")),
                Arguments.of("duplicate suite id", VALID.replace("id: bordes", "id: basicos")),
                Arguments.of("overlapping classes", VALID.replace("ej4.EdgeTest", "ej4.BasicTest")),
                Arguments.of("unknown scoring", VALID.replace("scoring: proportional", "scoring: lenient")),
                Arguments.of("no suites", "schemaVersion: 1\nprofile: java21-junit\nsuites: []\n"),
                Arguments.of("exactly 256 KiB", padToBytes(VALID, ValidateGradingConfig.MAX_GRADING_CONFIG_BYTES)),
                Arguments.of("one byte over 256 KiB",
                        padToBytes(VALID, ValidateGradingConfig.MAX_GRADING_CONFIG_BYTES + 1)));
    }

    // Appends an ASCII comment line so the draft has exactly that many UTF-8 bytes.
    private static String padToBytes(final String yaml, final int bytes) {
        final String padded = yaml + "#" + "x".repeat(bytes - yaml.length() - 1);
        assertThat(padded.getBytes(StandardCharsets.UTF_8)).hasSize(bytes);
        return padded;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("drafts")
    void theEndpointRejectsExactlyWhatTheDispatchFails(final String name, final String yaml) {
        final boolean endpointRejects = endpointRejects(yaml);
        final GradingJobState dispatchState = dispatch(yaml);

        assertThat(dispatchState).isIn(GradingJobState.INFRA_FAILED, GradingJobState.DISPATCHED);
        assertThat(endpointRejects)
                .as("endpoint rejects %s iff dispatch marks INFRA_FAILED", name)
                .isEqualTo(dispatchState == GradingJobState.INFRA_FAILED);
    }

    private boolean endpointRejects(final String yaml) {
        try {
            validate.validate(yaml);
            return false;
        } catch (final GradingParseException | ApiException ex) {
            return true;
        }
    }

    // Runs one PENDING job whose tests tarball carries the draft and whose
    // downloads and dispatch always succeed, so only the grading.yml can fail it.
    private GradingJobState dispatch(final String yaml) {
        final Map<String, String> entries = new LinkedHashMap<>();
        entries.put("org-tests-abc/tests/generated/GeneratedChallengeTests.java", "class GeneratedChallengeTests {}");
        entries.put("org-tests-abc/tests/generated/grading.yml", yaml);
        final byte[] testsTarball = TestTarballs.tarGz(entries);
        final FakeGradingPipeline pipeline = new FakeGradingPipeline();
        final PipelineTargets targets = org.mockito.Mockito.mock(PipelineTargets.class);
        org.mockito.Mockito.when(targets.findById(1L)).thenReturn(java.util.Optional.of(TARGET));
        final PipelineTargetResolver resolver = org.mockito.Mockito.mock(PipelineTargetResolver.class);
        org.mockito.Mockito.when(resolver.resolve(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(new ar.edu.utn.frc.tup.p4.grading.domain.TargetOption(1L, "default", PipelineTargetKind.GITHUB_ACTIONS, true, true));
        final PipelineRouter router = new PipelineRouter(java.util.List.of(pipeline), targets);
        final PendingJobStep step = new PendingJobStep(
                new TarballDownloader(ref -> ref.repo().equals("org/tests")
                        ? testsTarball
                        : ("tarball:" + ref.repo()).getBytes(StandardCharsets.UTF_8)),
                parser, router, resolver, new JobOutcomePorts(new AcceptingWriter(), () -> { }),
                new JobRetryPolicies(new RetryPolicy(new RetryConfig(3, Duration.ofSeconds(1), Duration.ofSeconds(30), 2)), new RetryPolicy(new RetryConfig(3, Duration.ofSeconds(1), Duration.ofSeconds(30), 2))),
                Clock.fixed(Instant.parse("2026-10-16T12:00:00Z"), ZoneOffset.UTC));
        final GradingJob job = GradingJob.pending(7L, UUID.randomUUID(), new GradingInputs(
                new RepoRef("org/source", SHA), new RepoRef("org/tests", SHA), "tests/generated"));
        step.process(job);
        return job.getState();
    }

    /** Accepts every write, so the job state reflects the step's decision. */
    private static final class AcceptingWriter implements GradingJobWriter {

        @Override
        public boolean markDispatched(final GradingJob job, final DispatchRecord record) {
            return true;
        }

        @Override
        public boolean markInfraFailed(final GradingJob job) {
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
