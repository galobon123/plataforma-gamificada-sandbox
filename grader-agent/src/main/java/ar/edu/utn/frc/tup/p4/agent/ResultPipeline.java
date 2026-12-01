package ar.edu.utn.frc.tup.p4.agent;

import ar.edu.utn.frc.tup.p4.agent.manifest.VitestSuite;
import ar.edu.utn.frc.tup.p4.agent.normalize.ResultNormalizer;
import ar.edu.utn.frc.tup.p4.agent.read.ResultsFile;
import ar.edu.utn.frc.tup.p4.agent.read.ResultsFileException;
import ar.edu.utn.frc.tup.p4.agent.result.AgentResult;
import ar.edu.utn.frc.tup.p4.agent.result.Cause;
import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import ar.edu.utn.frc.tup.p4.agent.result.Evidence;
import ar.edu.utn.frc.tup.p4.agent.result.ResultBudget;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerRun;
import ar.edu.utn.frc.tup.p4.runner.result.InvalidResultsException;
import ar.edu.utn.frc.tup.p4.runner.result.ResultsJsonReader;
import ar.edu.utn.frc.tup.p4.runner.result.RunnerResults;
import ar.edu.utn.frc.tup.p4.runner.result.SuiteResult;
import ar.edu.utn.frc.tup.p4.runner.result.SuiteStatus;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** From the runner's outcome to the result the agent publishes (D11). */
public final class ResultPipeline {

    /**
     * Threshold of host CPU stall percentage relative to wall time (30%)
     * above which a suite timeout is attributed to host saturation rather than
     * student code (03-aislamiento.md).
     */
    public static final int HOST_STALL_PERCENT = 30;

    /** Multiplier to compute percentage without floating point arithmetic. */
    private static final int PERCENT_SCALE = 100;

    /** results.json may be this many times max_result_bytes (D3). */
    public static final int READ_FACTOR = 4;

    /** Reader of the runner's contract. */
    private final ResultsJsonReader reader = new ResultsJsonReader();
    /** Grouping and normalization. */
    private final ResultNormalizer normalizer = new ResultNormalizer();
    /** The job's {@code max_result_bytes}, from the manifest. */
    private final long resultCap;
    /** What the result may take: the cap less the caller's envelope. */
    private final long budget;
    /** Suite id to component id of a schema-version 2 manifest, empty for version 1. */
    private final Map<String, String> suiteComponents;

    /**
     * Creates the pipeline for one job (the agent grades one job per run).
     *
     * @param maxResultBytes the cap on the whole POST body, from the manifest
     * @param envelopeBytes  most bytes the caller's envelope can take
     */
    public ResultPipeline(long maxResultBytes, long envelopeBytes) {
        this(maxResultBytes, envelopeBytes, Map.of());
    }

    /**
     * Creates the pipeline for one job of a manifest that may carry a composition. The result is put in the
     * version the manifest asked for before it is fitted, so the tags count against the cap.
     *
     * @param maxResultBytes  the cap on the whole POST body, from the manifest
     * @param envelopeBytes   most bytes the caller's envelope can take
     * @param components     suite id to component id from the manifest, empty for version 1
     */
    public ResultPipeline(long maxResultBytes, long envelopeBytes, Map<String, String> components) {
        this.suiteComponents = Map.copyOf(components);
        // The manifest is untrusted (a bad cap becomes a result), the
        // envelope is code: it must leave room for a bare INFRA_ERROR with
        // empty evidence, so fit always has an answer that fits.
        if (envelopeBytes < 0 || envelopeBytes > ResultBudget.MAX_ENVELOPE_BYTES) {
            throw new IllegalArgumentException("envelopeBytes " + envelopeBytes + " is outside [0, "
                    + ResultBudget.MAX_ENVELOPE_BYTES + "]");
        }
        this.resultCap = maxResultBytes;
        this.budget = maxResultBytes - envelopeBytes;
    }

    /**
     * Builds the result; the envelope wraps {@code AgentResultJson.render(it)}.
     *
     * @param outcome   how the container ended
     * @param outputDir the runner's output directory
     * @param evidence  runner output; null is sent as empty evidence
     * @return the result, fitted to the cap less the envelope
     */
    public AgentResult build(RunnerOutcome outcome, Path outputDir, Evidence evidence) {
        // The caller POSTs its envelope (at most envelopeBytes) around exactly
        // AgentResultJson.render(result); the whole body stays within the cap.
        if (!ResultBudget.isValidLimit(resultCap)) {
            return ResultBudget.invalidLimit(resultCap);
        }
        Evidence captured = evidence == null ? new Evidence("", "", false) : evidence;
        return ResultBudget.fit(unbounded(outcome, outputDir, captured).forComposition(suiteComponents), budget);
    }

    /**
     * Builds the result of a job that ran behind the layer 1 supervisor; the envelope wraps
     * {@code AgentResultJson.render(it)}, as with {@link #build}.
     *
     * @param run    how the container ended and what it wrote
     * @param nonce  the nonce that frames the envelope of the supervisor
     * @param suites the suites of the manifest
     * @return the result, fitted to the cap less the envelope
     */
    public AgentResult buildVitest(RunnerRun run, String nonce, List<VitestSuite> suites) {
        if (!ResultBudget.isValidLimit(resultCap)) {
            return ResultBudget.invalidLimit(resultCap);
        }
        return ResultBudget.fit(new VitestResults().build(run, nonce, suites).forComposition(suiteComponents), budget);
    }

    /** Fits a supervised .NET result to the existing response budget.
     * @param run container outcome
     * @param nonce supervisor correlation secret
     * @param suites validated selections
     * @return bounded result
     */
    public AgentResult buildDotnet(RunnerRun run, String nonce, List<SuiteSpec> suites) {
        return buildDotnet(run, nonce, suites, false);
    }

    /** Fits a supervised .NET result, optionally from a web service job.
     * @param run container outcome
     * @param nonce supervisor correlation secret
     * @param suites validated selections
     * @param web true when the job ran a service
     * @return bounded result
     */
    public AgentResult buildDotnet(RunnerRun run, String nonce, List<SuiteSpec> suites, boolean web) {
        if (!ResultBudget.isValidLimit(resultCap)) {
            return ResultBudget.invalidLimit(resultCap);
        }
        return ResultBudget.fit(new DotnetResults().build(run, nonce, suites, web).forComposition(suiteComponents),
                budget);
    }

    /** Fits the result of a Spring Boot exercise, whose suites boot the application inside the JVM of the tests.
     * @param run container outcome
     * @param nonce supervisor correlation secret
     * @param suites validated selections
     * @return bounded result
     */
    public AgentResult buildJavaWeb(RunnerRun run, String nonce, List<SuiteSpec> suites) {
        if (!ResultBudget.isValidLimit(resultCap)) {
            return ResultBudget.invalidLimit(resultCap);
        }
        return ResultBudget.fit(new JavaWebResults().build(run, nonce, suites).forComposition(suiteComponents),
                budget);
    }

    private AgentResult unbounded(RunnerOutcome outcome, Path outputDir, Evidence evidence) {
        return switch (outcome) {
            case RunnerOutcome.TimedOut timedOut -> AgentResult.infraError(
                    Cause.of(CauseCode.WALL_CLOCK_EXCEEDED, "container wall clock exceeded"), evidence);
            case RunnerOutcome.OomKilled oomKilled -> AgentResult.oom(evidence);
            case RunnerOutcome.Exited exited -> exited.exitCode() == 0
                    ? fromResultsFile(outputDir, evidence)
                    : AgentResult.infraError(Cause.of(CauseCode.RUNNER_FAILED,
                            "the runner exited with code " + exited.exitCode()), evidence);
        };
    }

    private AgentResult fromResultsFile(Path outputDir, Evidence evidence) {
        byte[] content;
        try {
            content = ResultsFile.read(outputDir, readCap(resultCap));
        } catch (ResultsFileException e) {
            return AgentResult.infraError(Cause.of(e.code(), e.getMessage()), evidence);
        }
        RunnerResults parsed;
        try {
            parsed = reader.parse(content);
        } catch (InvalidResultsException e) {
            return AgentResult.infraError(Cause.of(CauseCode.RESULTS_INVALID, e.getMessage()), evidence);
        }
        for (SuiteResult suite : parsed.suites()) {
            if (isHostTimeout(suite)) {
                return AgentResult.infraError(
                        Cause.of(CauseCode.WALL_CLOCK_EXCEEDED,
                                "suite " + suite.id() + " timed out with host CPU stall ("
                                        + suite.cpuStallMs() + "ms stall in " + suite.wallMs() + "ms wall)"),
                        evidence);
            }
        }
        return AgentResult.completed(normalizer.normalize(parsed), evidence);
    }

    private static boolean isHostTimeout(SuiteResult suite) {
        if (suite.status() != SuiteStatus.TIMEOUT) {
            return false;
        }
        Long stall = suite.cpuStallMs();
        Long wall = suite.wallMs();
        if (stall == null || wall == null || wall <= 0) {
            return false;
        }
        return stall * PERCENT_SCALE >= wall * HOST_STALL_PERCENT;
    }

    private static long readCap(long maxResultBytes) {
        // Valid caps are at most 2 MiB, so this cannot overflow.
        return maxResultBytes * READ_FACTOR;
    }
}
