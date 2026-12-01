package ar.edu.utn.frc.tup.p4.agent;

import ar.edu.utn.frc.tup.p4.agent.GradingFlowException.Stage;
import ar.edu.utn.frc.tup.p4.agent.api.ApiException;
import ar.edu.utn.frc.tup.p4.agent.api.GradingApi;
import ar.edu.utn.frc.tup.p4.agent.manifest.JobManifest;
import ar.edu.utn.frc.tup.p4.agent.manifest.ManifestComponentSpec;
import ar.edu.utn.frc.tup.p4.agent.manifest.ManifestGrading;
import ar.edu.utn.frc.tup.p4.agent.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.agent.manifest.VitestSuite;
import ar.edu.utn.frc.tup.p4.agent.result.AgentResult;
import ar.edu.utn.frc.tup.p4.agent.result.AgentResultJson;
import ar.edu.utn.frc.tup.p4.agent.result.Cause;
import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import ar.edu.utn.frc.tup.p4.agent.result.Compilation;
import ar.edu.utn.frc.tup.p4.agent.result.CompilationState;
import ar.edu.utn.frc.tup.p4.agent.result.ComponentRun;
import ar.edu.utn.frc.tup.p4.agent.result.Evidence;
import ar.edu.utn.frc.tup.p4.agent.result.JobStatus;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedResult;
import ar.edu.utn.frc.tup.p4.agent.result.PerComponentResults;
import ar.edu.utn.frc.tup.p4.agent.result.ResultBudget;
import ar.edu.utn.frc.tup.p4.agent.run.ContainerRunner;
import ar.edu.utn.frc.tup.p4.agent.run.RunException;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerJob;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerRun;
import ar.edu.utn.frc.tup.p4.agent.run.SourceArchive;
import ar.edu.utn.frc.tup.p4.agent.run.SourceArchive.PreparedInput;
import ar.edu.utn.frc.tup.p4.agent.run.SourceRoot;
import ar.edu.utn.frc.tup.p4.agent.run.SupervisedJob;
import ar.edu.utn.frc.tup.p4.agent.run.SupervisedJob.RuntimeKind;
import ar.edu.utn.frc.tup.p4.agent.run.SupervisedStdin;
import ar.edu.utn.frc.tup.p4.agent.run.TestsArchive;
import ar.edu.utn.frc.tup.p4.agent.run.TestsArchiveEmptyException;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import ar.edu.utn.frc.tup.p4.runner.suites.SuitesJsonWriter;
import ar.edu.utn.frc.tup.p4.runner.suites.SuitesSpec;
import java.io.ByteArrayInputStream;
import java.net.HttpURLConnection;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** Grades one job: manifest, archives, container, result (HU-3.2-T3, T4). */
// The single coordinator of a job's whole lifecycle: claim, archives, container(s), result. Splitting it would
// scatter the one place that knows how a step's failure becomes a published result.
@SuppressWarnings("PMD.GodClass")
public final class GradingFlow {

    /** Tries for the manifest while the job is not ready: about a minute. */
    static final int MANIFEST_ATTEMPTS = 31;
    /** Wait between two tries for the manifest. */
    static final Duration NOT_READY_PAUSE = Duration.ofSeconds(2);

    /** Tries to post the real result: the first and the retries after a transient failure. */
    static final int RESULT_ATTEMPTS = 4;
    /** Wait before the first retry of the result; it doubles after each one. */
    static final Duration RESULT_RETRY_PAUSE = Duration.ofSeconds(2);
    /**
     * Deadline of each try to post the real result. The api fails a RUNNING job once its
     * timeout plus 120 s pass, so the whole retry window must stay well inside that margin.
     */
    static final Duration RESULT_ATTEMPT_DEADLINE = Duration.ofSeconds(15);
    /** Longest wait between two tries, even if the server asks for more with Retry-After. */
    static final Duration RESULT_RETRY_MAX_PAUSE = Duration.ofSeconds(10);

    /** Problem code of a job that was dispatched but is not marked so yet. */
    private static final String NOT_READY = "JOB_NOT_READY";
    /** A failure of ours has no runner output to show. */
    private static final Evidence NO_OUTPUT = new Evidence("", "", false);

    /** Talks to the grading API. */
    private final GradingApi api;
    /** Runs the runner container. */
    private final ContainerRunner container;
    /** Existing folder where the run folder is created. */
    private final Path workDir;
    /** Waits between two tries for the manifest. */
    private final Pause pause;
    /** Posts the real result, again after a transient failure. */
    private final ResultPublisher results;

    /** A wait that tests replace. */
    @FunctionalInterface
    interface Pause {
        /**
         * Waits.
         *
         * @param time how long
         * @throws InterruptedException if the wait was interrupted
         */
        void of(Duration time) throws InterruptedException;
    }

    /** Sends a result body to the api; it knows which path to use. */
    @FunctionalInterface
    private interface Delivery {
        /**
         * Sends the body.
         *
         * @param body the result JSON
         * @throws ApiException if the call fails or the status is not 2xx
         */
        void send(byte[] body) throws ApiException;
    }

    /**
     * One step of the flow that can fail.
     *
     * @param <T> what the step produces
     */
    @FunctionalInterface
    private interface Step<T> {
        /**
         * Runs the step.
         *
         * @return what it produced
         * @throws ApiException if a call to the api failed
         * @throws RunException if the archives or the container failed
         */
        T run() throws ApiException, RunException;
    }

    /**
     * Creates the flow.
     *
     * @param gradingApi the API client
     * @param runner     runs the runner container
     * @param work       existing folder, same path on the host and the agent
     */
    public GradingFlow(GradingApi gradingApi, ContainerRunner runner, Path work) {
        this(gradingApi, runner, work, Thread::sleep);
    }

    GradingFlow(GradingApi gradingApi, ContainerRunner runner, Path work, Pause wait) {
        this(gradingApi, runner, work, wait, RESULT_ATTEMPT_DEADLINE);
    }

    GradingFlow(GradingApi gradingApi, ContainerRunner runner, Path work, Pause wait, Duration attemptDeadline) {
        this.api = Objects.requireNonNull(gradingApi, "gradingApi");
        this.container = Objects.requireNonNull(runner, "runner");
        this.workDir = Objects.requireNonNull(work, "work");
        this.pause = Objects.requireNonNull(wait, "wait");
        this.results = new ResultPublisher(api, pause, Objects.requireNonNull(attemptDeadline, "attemptDeadline"));
    }

    /**
     * Runs the flow once; the run folder is removed on every path.
     *
     * @throws GradingFlowException if a step failed; see its stage
     */
    public void run() throws GradingFlowException {
        JobManifest manifest = obtain();
        // Once the job is claimed every failure, expected or not, becomes a result.
        try {
            grade(manifest);
        } catch (StepFailure failure) {
            throw afterClaim(body -> api.publishResult(manifest, body), failure);
        } catch (RuntimeException e) {
            throw afterClaim(body -> api.publishResult(manifest, body), unexpected(e));
        }
    }

    private JobManifest obtain() throws GradingFlowException {
        try {
            return claim();
        } catch (ApiException e) {
            if (e.status() == HttpURLConnection.HTTP_OK) {
                // A 200 means the server already claimed the job, whatever failed after it.
                // There is no manifest, so the result goes to the configured job.
                throw afterClaim(api::publishResult,
                        new StepFailure(CauseCode.MANIFEST_REJECTED, String.valueOf(e.getMessage()), e));
            }
            throw new GradingFlowException(Stage.MANIFEST, "the manifest could not be used: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GradingFlowException(Stage.MANIFEST,
                    "interrupted while waiting for the job to be ready", e);
        } catch (RuntimeException e) {
            // Whether the claim happened is not known, so nothing is published.
            throw new GradingFlowException(Stage.MANIFEST, unexpected(e).getMessage(), e);
        }
    }

    // The message of an unchecked failure can quote the archive or the response.
    private static StepFailure unexpected(RuntimeException e) {
        return new StepFailure(CauseCode.INTERNAL_ERROR, "unexpected failure: " + e.getClass().getSimpleName(), e);
    }

    private JobManifest claim() throws ApiException, InterruptedException {
        // The dispatch reaches CI before DISPATCHED is committed. The coordinator
        // commits each job in its own transaction (PR #261), so the job reads not
        // ready only for the HTTP dispatch window before that commit; any other
        // rejection is final.
        for (int attempt = 1; attempt < MANIFEST_ATTEMPTS; attempt++) {
            try {
                return api.fetchManifest();
            } catch (ApiException e) {
                if (!isNotReady(e)) {
                    throw e;
                }
            }
            pause.of(NOT_READY_PAUSE);
        }
        return api.fetchManifest();
    }

    private static boolean isNotReady(ApiException e) {
        return e.kind() == ApiException.Kind.REJECTED && e.status() == HttpURLConnection.HTTP_CONFLICT
                && e.code().filter(NOT_READY::equals).isPresent();
    }

    private void grade(JobManifest manifest) throws StepFailure, GradingFlowException {
        byte[] downloaded = attempt(CauseCode.DOWNLOAD_FAILED, () -> api.downloadSource(manifest));
        byte[] tests = attempt(CauseCode.DOWNLOAD_FAILED, () -> api.downloadTests(manifest));
        if (manifest.components() != null) {
            gradePerComponent(manifest, downloaded, tests);
            return;
        }
        // A composition graded from a folder of the repository gives every runtime that folder as its project root,
        // so none of them builds what lives outside it (a leftover file at the repository root, another component).
        byte[] source = manifest.sourceRoot().isEmpty() ? downloaded : attempt(CauseCode.SOURCE_ARCHIVE_REJECTED,
                () -> SourceRoot.reroot(downloaded, manifest.sourceRoot().get()));
        RunnerKind kind = manifest.runner().kind();
        if (kind == RunnerKind.JUNIT) {
            gradeJunit(manifest, source, tests);
            return;
        }
        // A kind the manifest parser knows but no runtime runs is a bug of this agent: never fall back to Java.
        SupervisedRuntime runtime = SupervisedRuntime.of(kind)
                .orElseThrow(() -> new IllegalStateException("no supervised runtime for runner.kind " + kind.wire()));
        gradeSupervised(manifest, runtime, source, tests);
    }

    // One container per selected component, serially; a support component (no runner) never runs on its own.
    // Every component runs regardless of another's outcome, except an INFRA_ERROR: it stops the loop early,
    // since the merge would discard the remaining work anyway (D4, docs/app_doc/composition-per-component.md).
    private void gradePerComponent(JobManifest manifest, byte[] source, byte[] tests)
            throws StepFailure, GradingFlowException {
        Map<String, String> suiteComponents = manifest.suiteComponents();
        List<ComponentRun> runs = new ArrayList<>();
        for (ManifestComponentSpec spec : manifest.components()) {
            if (spec.runner() == null) {
                continue;
            }
            ComponentRun run = runComponent(manifest, spec, source, tests, suiteComponents);
            runs.add(run);
            if (run.result().status() == JobStatus.INFRA_ERROR) {
                break;
            }
        }
        AgentResult merged = fitToCap(manifest, PerComponentResults.merge(runs, combinedEvidence(runs)));
        publish(manifest, merged);
        if (merged.status() == JobStatus.INFRA_ERROR) {
            List<String> failedComponentIds = runs.stream()
                    .filter(run -> run.result().status() == JobStatus.INFRA_ERROR)
                    .map(ComponentRun::componentId)
                    .toList();
            throw new GradingFlowException(GradingFlowException.Stage.AFTER_MANIFEST,
                    "the job could not be graded (INFRA_ERROR sent): a component failed: " + failedComponentIds, null);
        }
    }

    private AgentResult fitToCap(JobManifest manifest, AgentResult merged) {
        long cap = manifest.components().stream()
                .filter(spec -> spec.runner() != null)
                .mapToLong(spec -> spec.runner().maxResultBytes())
                .min().orElseThrow();
        if (!ResultBudget.isValidLimit(cap)) {
            return ResultBudget.invalidLimit(cap);
        }
        long envelope = AgentResultJson.envelopeBytes(api.jobId());
        return ResultBudget.fit(merged, cap - envelope);
    }

    // The detail travels in the evidence, not a log line: this agent has no logger (its evidence IS its
    // diagnostic output), and a log a professor cannot read would not help them tell a wrong tests_root
    // apart from a genuinely untested component (review of #745).
    private static AgentResult noHiddenTestsResult(String componentId, String detail) {
        Compilation compilation = new Compilation(CompilationState.FAILED, "no_hidden_tests");
        NormalizedResult empty = new NormalizedResult(compilation, List.of(), List.of());
        String stderr = "component '" + componentId + "' has no hidden tests to run: " + detail;
        return AgentResult.completed(empty, new Evidence("", stderr, false));
    }

    // Isolates one component's own infra failure into its own outcome, instead of letting it abort the whole
    // job the way a single-container failure does today: PerComponentResults.merge decides from there.
    private ComponentRun runComponent(JobManifest manifest, ManifestComponentSpec spec, byte[] source, byte[] tests,
                                      Map<String, String> suiteComponents) {
        try {
            return new ComponentRun(spec.componentId(),
                    gradeComponent(manifest, spec, source, tests, suiteComponents));
        } catch (StepFailure failure) {
            Cause cause = Cause.of(failure.code(), "component '" + spec.componentId() + "': " + failure.getMessage());
            return new ComponentRun(spec.componentId(), AgentResult.infraError(cause, NO_OUTPUT));
        }
    }

    // Suites of one component, in both shapes the manifest may carry: ownSpec is null when the component has no
    // JUnit-shaped suite of its own, ownVitestSuites is empty when it has no Vitest one. Bundled together so the
    // two grading methods below take one parameter instead of three (#746 review).
    record ComponentSuites(Map<String, String> ownSuites, SuitesSpec ownSpec,
                            List<VitestSuite> ownVitestSuites) {
    }

    private AgentResult gradeComponent(JobManifest manifest, ManifestComponentSpec spec, byte[] source, byte[] tests,
                                       Map<String, String> suiteComponents) throws StepFailure {
        Map<String, String> ownSuites = suiteComponents.entrySet().stream()
                .filter(entry -> spec.componentId().equals(entry.getValue()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        if (ownSuites.isEmpty()) {
            return noHiddenTestsResult(spec.componentId(), "no suite is mapped to this component");
        }
        SuitesSpec ownSpec = null;
        if (manifest.grading().suites() != null) {
            List<SuiteSpec> matchingSuites = manifest.grading().suites().suites().stream()
                    .filter(suite -> ownSuites.containsKey(suite.id()))
                    .toList();
            if (!matchingSuites.isEmpty()) {
                ownSpec = new SuitesSpec(matchingSuites);
            }
        }
        List<VitestSuite> ownVitestSuites = manifest.grading().vitestSuites().stream()
                .filter(suite -> ownSuites.containsKey(suite.id()))
                .toList();
        ComponentSuites suites = new ComponentSuites(ownSuites, ownSpec, ownVitestSuites);
        RunnerKind kind = spec.runner().kind();
        if (kind == RunnerKind.JUNIT) {
            return gradeComponentJunit(manifest, spec, source, tests, suites);
        }
        SupervisedRuntime runtime = SupervisedRuntime.of(kind)
                .orElseThrow(() -> new IllegalStateException("no supervised runtime for runner.kind " + kind.wire()));
        return gradeComponentSupervised(manifest, spec, runtime, source, tests, suites);
    }

    AgentResult gradeComponentJunit(JobManifest manifest, ManifestComponentSpec spec, byte[] source,
                                    byte[] tests, ComponentSuites suites) throws StepFailure {
        if (suites.ownSpec() == null) {
            return noHiddenTestsResult(spec.componentId(), "no JUnit suite mapped to this component");
        }
        byte[] componentSource = ".".equals(spec.sourceRoot()) ? source : attempt(CauseCode.SOURCE_ARCHIVE_REJECTED,
                () -> SourceRoot.reroot(source, spec.sourceRoot()));
        byte[] suitesJson = SuitesJsonWriter.render(suites.ownSpec());
        byte[] stdin;
        try {
            stdin = TestsArchive.repack(tests, spec.testsRoot());
        } catch (TestsArchiveEmptyException e) {
            return noHiddenTestsResult(spec.componentId(), "no file under tests_root '" + spec.testsRoot() + "'");
        } catch (RunException e) {
            throw new StepFailure(CauseCode.TESTS_ARCHIVE_REJECTED, String.valueOf(e.getMessage()), e);
        }
        try (PreparedInput input = attempt(CauseCode.RUN_FOLDER_UNAVAILABLE, () -> SourceArchive.open(workDir))) {
            attempt(CauseCode.SOURCE_ARCHIVE_REJECTED, () -> {
                SourceArchive.fill(input, new ByteArrayInputStream(componentSource), suitesJson);
                return input;
            });
            RunnerJob job = new RunnerJob(spec.runner().image(), spec.runner().limits(), input.inputDir(),
                    input.outputDir(), manifest.jobId());
            RunnerRun run = attempt(CauseCode.RUNNER_UNAVAILABLE, () -> container.run(job, stdin));
            long envelope = AgentResultJson.envelopeBytes(api.jobId());
            return new ResultPipeline(spec.runner().maxResultBytes(), envelope, suites.ownSuites())
                    .build(run.outcome(), input.outputDir(), run.evidence());
        }
    }

    private AgentResult gradeComponentSupervised(JobManifest manifest, ManifestComponentSpec spec,
                                                 SupervisedRuntime runtime, byte[] source, byte[] tests,
                                                 ComponentSuites suites) throws StepFailure {
        SupervisedJob.RuntimeKind kind = runtime.runtimeKind();
        byte[] componentSource = ".".equals(spec.sourceRoot()) ? source : attempt(CauseCode.SOURCE_ARCHIVE_REJECTED,
                () -> SourceRoot.reroot(source, spec.sourceRoot()));
        byte[] testsTar;
        try {
            testsTar = TestsArchive.repack(tests, spec.testsRoot(), kind.testLanguage());
        } catch (TestsArchiveEmptyException e) {
            return noHiddenTestsResult(spec.componentId(), "no file under tests_root '" + spec.testsRoot()
                    + "' for language " + kind.testLanguage());
        } catch (RunException e) {
            throw new StepFailure(CauseCode.TESTS_ARCHIVE_REJECTED, String.valueOf(e.getMessage()), e);
        }
        byte[] bundle = attempt(CauseCode.SOURCE_ARCHIVE_REJECTED, () -> kind.assemble(componentSource, testsTar));
        String nonce = SupervisedStdin.newNonce();
        byte[] stdin = attempt(CauseCode.RUNNER_UNAVAILABLE,
                () -> SupervisedStdin.encode(nonce, SupervisedStdin.runner(kind), bundle));
        SupervisedJob job = new SupervisedJob(spec.runner().image(), spec.runner().limits(), manifest.jobId(), kind);
        RunnerRun run = attempt(CauseCode.RUNNER_UNAVAILABLE, () -> container.runSupervised(job, stdin));
        long envelope = AgentResultJson.envelopeBytes(api.jobId());
        ManifestGrading ownGrading = spec.runner().kind() == RunnerKind.VITEST
                ? new ManifestGrading(manifest.grading().overlay(), suites.ownVitestSuites())
                : new ManifestGrading(manifest.grading().overlay(), suites.ownSpec());
        return runtime.result(new ResultPipeline(spec.runner().maxResultBytes(), envelope, suites.ownSuites()), run,
                nonce, ownGrading);
    }

    // Human-readable only: scoring never reads it. Shows which component produced what, in manifest order.
    private static Evidence combinedEvidence(List<ComponentRun> runs) {
        StringBuilder stdout = new StringBuilder();
        StringBuilder stderr = new StringBuilder();
        boolean truncated = false;
        for (ComponentRun run : runs) {
            Evidence evidence = run.result().evidence();
            if (evidence == null) {
                continue;
            }
            appendEvidence(stdout, run.componentId(), evidence.stdout());
            appendEvidence(stderr, run.componentId(), evidence.stderr());
            truncated |= evidence.truncated();
        }
        return new Evidence(stdout.toString(), stderr.toString(), truncated);
    }

    private static void appendEvidence(StringBuilder into, String componentId, String text) {
        if (into.length() > 0) {
            into.append('\n');
        }
        into.append("=== ").append(componentId).append(" ===\n").append(text);
    }

    private void gradeJunit(JobManifest manifest, byte[] source, byte[] tests) throws StepFailure {
        byte[] stdin = attempt(CauseCode.TESTS_ARCHIVE_REJECTED,
                () -> TestsArchive.repack(tests, manifest.paths().testsPath()));
        try (PreparedInput input = attempt(CauseCode.RUN_FOLDER_UNAVAILABLE, () -> SourceArchive.open(workDir))) {
            attempt(CauseCode.SOURCE_ARCHIVE_REJECTED, () -> {
                SourceArchive.fill(input, new ByteArrayInputStream(source), manifest.suitesJson());
                return input;
            });
            RunnerJob job = new RunnerJob(manifest.runner().image(), manifest.runner().limits(), input.inputDir(),
                    input.outputDir(), manifest.jobId());
            RunnerRun run = attempt(CauseCode.RUNNER_UNAVAILABLE, () -> container.run(job, stdin));
            // The body is the result plus the job id, and the cap is on the body.
            long envelope = AgentResultJson.envelopeBytes(api.jobId());
            AgentResult result = new ResultPipeline(manifest.runner().maxResultBytes(), envelope,
                    manifest.suiteComponents()).build(run.outcome(), input.outputDir(), run.evidence());
            publish(manifest, result);
        }
    }

    // A supervised job has no run folder: the project and the tests travel in the bundle on stdin and the reports come
    // back in the envelope on stdout.
    private void gradeSupervised(JobManifest manifest, SupervisedRuntime runtime, byte[] source, byte[] tests)
            throws StepFailure {
        RuntimeKind kind = runtime.runtimeKind();
        byte[] testsTar = attempt(CauseCode.TESTS_ARCHIVE_REJECTED,
                () -> TestsArchive.repack(tests, manifest.paths().testsPath(), kind.testLanguage()));
        byte[] bundle = attempt(CauseCode.SOURCE_ARCHIVE_REJECTED, () -> kind.assemble(source, testsTar));
        String nonce = SupervisedStdin.newNonce();
        byte[] stdin = attempt(CauseCode.RUNNER_UNAVAILABLE,
                () -> SupervisedStdin.encode(nonce, SupervisedStdin.runner(kind), bundle));
        SupervisedJob job = new SupervisedJob(manifest.runner().image(), manifest.runner().limits(), manifest.jobId(),
                kind);
        RunnerRun run = attempt(CauseCode.RUNNER_UNAVAILABLE, () -> container.runSupervised(job, stdin));
        long envelope = AgentResultJson.envelopeBytes(api.jobId());
        publish(manifest, runtime.result(new ResultPipeline(manifest.runner().maxResultBytes(), envelope,
                manifest.suiteComponents()), run, nonce, manifest.grading()));
    }

    private void publish(JobManifest manifest, AgentResult result) throws StepFailure {
        // The body is the result plus the job id, and the cap is on the body.
        byte[] body = AgentResultJson.render(api.jobId(), result);
        attempt(CauseCode.RESULT_NOT_DELIVERED, () -> {
            results.publish(manifest, body);
            return body;
        });
    }

    private GradingFlowException afterClaim(Delivery delivery, StepFailure failure) {
        // Without a result the job hangs until its timeout. If the real POST
        // was the failure, repeating it is a no-op for the api when the first
        // one arrived, and a rescue when it did not. A 409 on any call means
        // the job is no longer this run's: the fallback would get the same 409.
        if (isStale(failure)) {
            return ended(failure, "INFRA_ERROR not sent: the job is no longer ours", null);
        }
        AgentResult infraError = AgentResult.infraError(Cause.of(failure.code(), failure.getMessage()), NO_OUTPUT);
        try {
            delivery.send(AgentResultJson.render(api.jobId(), infraError));
        } catch (ApiException e) {
            return ended(failure, "INFRA_ERROR not delivered", e);
        }
        return ended(failure, "INFRA_ERROR sent", null);
    }

    private static boolean isStale(StepFailure failure) {
        return failure.original() instanceof ApiException e && e.kind() == ApiException.Kind.REJECTED
                && e.status() == HttpURLConnection.HTTP_CONFLICT;
    }

    private static GradingFlowException ended(StepFailure failure, String outcome, ApiException undelivered) {
        GradingFlowException ended = new GradingFlowException(Stage.AFTER_MANIFEST,
                "the job could not be graded (" + outcome + "): " + failure.getMessage(), failure.original());
        if (undelivered != null) {
            ended.addSuppressed(undelivered);
        }
        return ended;
    }

    private static <T> T attempt(CauseCode code, Step<T> step) throws StepFailure {
        try {
            return step.run();
        } catch (ApiException | RunException e) {
            // Their messages are written to carry no token, body or entry name.
            throw new StepFailure(code, String.valueOf(e.getMessage()), e);
        }
    }
}
