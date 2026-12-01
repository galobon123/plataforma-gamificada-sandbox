package ar.edu.utn.frc.tup.p4.agent;

import ar.edu.utn.frc.tup.p4.agent.manifest.ManifestGrading;
import ar.edu.utn.frc.tup.p4.agent.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.agent.result.AgentResult;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerRun;
import ar.edu.utn.frc.tup.p4.agent.run.SupervisedJob.RuntimeKind;
import java.util.Arrays;
import java.util.Optional;

/**
 * The runtimes the agent runs behind the layer 1 supervisor, by the {@code runner.kind} of the manifest: what the
 * container needs ({@link RuntimeKind}) and how the envelope becomes a result. {@link RunnerKind#JUNIT} is not one of
 * them: the Java runner has its own path in {@link GradingFlow}.
 */
enum SupervisedRuntime {

    /** Vitest: the suites of the manifest are test files and names. */
    VITEST(RunnerKind.VITEST, RuntimeKind.VITEST,
            (pipeline, run, nonce, grading) -> pipeline.buildVitest(run, nonce, grading.vitestSuites())),
    /** MSTest on .NET: the suites of the manifest are classes and methods. */
    DOTNET(RunnerKind.DOTNET, RuntimeKind.DOTNET,
            (pipeline, run, nonce, grading) -> pipeline.buildDotnet(run, nonce, grading.suites().suites())),
    /** An ASP.NET Core service graded over loopback inside the one container. */
    DOTNET_WEB(RunnerKind.DOTNET_WEB, RuntimeKind.DOTNET_WEB,
            (pipeline, run, nonce, grading) -> pipeline.buildDotnet(run, nonce, grading.suites().suites(), true)),
    /** A Spring Boot suite that boots the application inside its own JVM. */
    SPRING(RunnerKind.JAVA_WEB, RuntimeKind.SPRING,
            (pipeline, run, nonce, grading) -> pipeline.buildJavaWeb(run, nonce, grading.suites().suites()));

    /** The kind of the manifest this runtime answers. */
    private final RunnerKind manifestKind;
    /** What the container of this runtime needs. */
    private final RuntimeKind containerKind;
    /** From the envelope to the result. */
    private final ResultBuilder results;

    SupervisedRuntime(RunnerKind kind, RuntimeKind container, ResultBuilder builder) {
        this.manifestKind = kind;
        this.containerKind = container;
        this.results = builder;
    }

    /**
     * Finds the runtime of a manifest.
     *
     * @param kind the {@code runner.kind} of the manifest
     * @return the runtime, empty for the Java runner or a kind this agent cannot run supervised
     */
    static Optional<SupervisedRuntime> of(RunnerKind kind) {
        return Arrays.stream(values()).filter(runtime -> runtime.manifestKind == kind).findFirst();
    }

    /**
     * The kind of the manifest this runtime answers.
     *
     * @return the manifest kind
     */
    RunnerKind runnerKind() {
        return manifestKind;
    }

    /**
     * What the container of this runtime needs.
     *
     * @return the container side of the runtime
     */
    RuntimeKind runtimeKind() {
        return containerKind;
    }

    /**
     * Builds the result of a run, fitted to the cap of the pipeline.
     *
     * @param pipeline the pipeline of the job
     * @param run      how the container ended and what it wrote
     * @param nonce    the nonce that frames the envelope
     * @param grading  the suites of the manifest
     * @return the result
     */
    AgentResult result(ResultPipeline pipeline, RunnerRun run, String nonce, ManifestGrading grading) {
        return results.build(pipeline, run, nonce, grading);
    }

    /** From the envelope of a run to its result, with the suites of the manifest in the shape of the runtime. */
    @FunctionalInterface
    private interface ResultBuilder {
        /**
         * Builds the result.
         *
         * @param pipeline the pipeline of the job
         * @param run      how the container ended and what it wrote
         * @param nonce    the nonce that frames the envelope
         * @param grading  the suites of the manifest
         * @return the result
         */
        AgentResult build(ResultPipeline pipeline, RunnerRun run, String nonce, ManifestGrading grading);
    }
}
