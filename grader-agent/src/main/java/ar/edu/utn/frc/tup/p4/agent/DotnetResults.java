package ar.edu.utn.frc.tup.p4.agent;

import ar.edu.utn.frc.tup.p4.agent.normalize.InvalidTrxReportException;
import ar.edu.utn.frc.tup.p4.agent.normalize.TrxNormalizer;
import ar.edu.utn.frc.tup.p4.agent.result.AgentResult;
import ar.edu.utn.frc.tup.p4.agent.result.Cause;
import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import ar.edu.utn.frc.tup.p4.agent.result.Compilation;
import ar.edu.utn.frc.tup.p4.agent.result.CompilationState;
import ar.edu.utn.frc.tup.p4.agent.result.Evidence;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedResult;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedSuite;
import ar.edu.utn.frc.tup.p4.agent.result.SuiteState;
import ar.edu.utn.frc.tup.p4.agent.run.RunException;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerRun;
import ar.edu.utn.frc.tup.p4.agent.run.SupervisedJob.RuntimeKind;
import ar.edu.utn.frc.tup.p4.agent.run.SupervisedReport;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import java.util.List;

/** .NET execution outcomes, without changing the published normalized result contract. */
final class DotnetResults {
    /** Trusted runner marker for compiler diagnostics, distinct from test failures. */
    private static final int COMPILATION_FAILED = 81;
    /** Trusted marker of the web runner: the service never answered the readiness probe in its window. */
    private static final int SERVICE_NOT_READY = 82;
    /** Trusted marker of the web runner: the service process exited before it was ready. */
    private static final int SERVICE_EXITED = 83;
    /** Report reader, isolated from other runs. */
    private final TrxNormalizer normalizer;

    DotnetResults() {
        normalizer = new TrxNormalizer();
    }

    AgentResult build(RunnerRun run, String nonce, List<SuiteSpec> suites) {
        return build(run, nonce, suites, false);
    }

    AgentResult build(RunnerRun run, String nonce, List<SuiteSpec> suites, boolean web) {
        Evidence raw = new Evidence("", run.evidence().stderr(), run.evidence().truncated());
        return switch (run.outcome()) {
            case RunnerOutcome.TimedOut ignored -> failure(CauseCode.WALL_CLOCK_EXCEEDED, raw);
            case RunnerOutcome.OomKilled ignored -> AgentResult.oom(raw);
            case RunnerOutcome.Exited ignored -> envelope(run, nonce, suites, raw, web);
        };
    }

    private AgentResult envelope(RunnerRun run, String nonce, List<SuiteSpec> suites, Evidence raw, boolean web) {
        try {
            SupervisedReport report = SupervisedReport.parse(run.evidence().stdout(), nonce,
                    RuntimeKind.DOTNET.reportName());
            if (web && report.survivingProcesses() > 0) {
                // A service that outlives its job cannot be trusted: nothing it reported is accepted.
                return AgentResult.infraError(Cause.of(CauseCode.SERVICE_PROCESS_SURVIVED,
                        "the service left processes behind after the run"), report.evidence());
            }
            return switch (report.result()) {
                case "FINISHED" -> finished(report, suites);
                case "WALL_LIMIT", "CPU_LIMIT" -> unfinished(suites, SuiteState.TIMEOUT, report.evidence());
                case "OUT_OF_MEMORY" -> unfinished(suites, SuiteState.OOM, report.evidence());
                case "LAYER1_TIMEOUT", "COMPILE_TIMEOUT" -> failure(CauseCode.WALL_CLOCK_EXCEEDED, report.evidence());
                default -> failure(CauseCode.RUNNER_FAILED, report.evidence());
            };
        } catch (RunException failure) {
            return failure(CauseCode.RUNNER_FAILED, raw);
        }
    }

    private AgentResult finished(SupervisedReport report, List<SuiteSpec> suites) {
        if (Integer.valueOf(COMPILATION_FAILED).equals(report.toolExitCode())) {
            return AgentResult.completed(new NormalizedResult(new Compilation(CompilationState.FAILED,
                    "C# compilation failed"), List.of(), List.of()), report.evidence());
        }
        if (Integer.valueOf(SERVICE_NOT_READY).equals(report.toolExitCode())) {
            // A service that never answers is the submission's outcome, scored like a timeout; no tests ran.
            return unfinished(suites, SuiteState.TIMEOUT, report.evidence());
        }
        if (Integer.valueOf(SERVICE_EXITED).equals(report.toolExitCode())) {
            return AgentResult.completed(new NormalizedResult(new Compilation(CompilationState.FAILED,
                    "the service exited before it was ready"), List.of(), List.of()), report.evidence());
        }
        if (report.junitXml().isEmpty()) {
            return failure(CauseCode.RESULTS_MISSING, report.evidence());
        }
        try {
            return AgentResult.completed(normalizer.normalize(report.junitXml().orElseThrow(), suites),
                    report.evidence());
        } catch (InvalidTrxReportException failure) {
            return failure(CauseCode.RESULTS_INVALID, report.evidence());
        }
    }

    private static AgentResult unfinished(List<SuiteSpec> suites, SuiteState state, Evidence evidence) {
        return AgentResult.completed(new NormalizedResult(new Compilation(CompilationState.OK),
                suites.stream().map(suite -> new NormalizedSuite(suite.id(), state, List.of())).toList(),
                List.of()), evidence);
    }

    private static AgentResult failure(CauseCode code, Evidence evidence) {
        return AgentResult.infraError(Cause.of(code, "the .NET execution did not produce valid grading evidence"), evidence);
    }
}
