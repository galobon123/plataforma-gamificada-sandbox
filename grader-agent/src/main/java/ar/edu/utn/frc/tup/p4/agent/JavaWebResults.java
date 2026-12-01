package ar.edu.utn.frc.tup.p4.agent;

import ar.edu.utn.frc.tup.p4.agent.normalize.InvalidJUnitReportException;
import ar.edu.utn.frc.tup.p4.agent.normalize.JUnitXmlNormalizer;
import ar.edu.utn.frc.tup.p4.agent.normalize.UnreportedSuiteException;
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
import ar.edu.utn.frc.tup.p4.agent.run.SupervisedReport;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import java.util.List;

/**
 * Outcomes of a Spring Boot exercise. The hidden tests boot the application inside the JVM of the suite, so there is
 * no service lifecycle to report: either the project compiles and the tests run, or it does not compile.
 */
final class JavaWebResults {
    /** Trusted runner marker for compiler diagnostics, distinct from test failures. */
    private static final int COMPILATION_FAILED = 81;
    /** Name of the report the runner script leaves for the agent. */
    private static final String REPORT = "junit.xml";
    /** Report reader, isolated from other runs. */
    private final JUnitXmlNormalizer normalizer;

    JavaWebResults() {
        normalizer = new JUnitXmlNormalizer();
    }

    AgentResult build(RunnerRun run, String nonce, List<SuiteSpec> suites) {
        Evidence raw = new Evidence("", run.evidence().stderr(), run.evidence().truncated());
        return switch (run.outcome()) {
            case RunnerOutcome.TimedOut ignored -> failure(CauseCode.WALL_CLOCK_EXCEEDED, raw);
            case RunnerOutcome.OomKilled ignored -> AgentResult.oom(raw);
            case RunnerOutcome.Exited ignored -> envelope(run, nonce, suites, raw);
        };
    }

    private AgentResult envelope(RunnerRun run, String nonce, List<SuiteSpec> suites, Evidence raw) {
        try {
            SupervisedReport report = SupervisedReport.parse(run.evidence().stdout(), nonce, REPORT);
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
                    "Java compilation failed"), List.of(), List.of()), report.evidence());
        }
        if (report.junitXml().isEmpty()) {
            return failure(CauseCode.RESULTS_MISSING, report.evidence());
        }
        try {
            return AgentResult.completed(normalizer.normalize(report.junitXml().orElseThrow(), suites),
                    report.evidence());
        } catch (UnreportedSuiteException unreported) {
            // Manifest text only: it names the suite and the hidden tests that never ran.
            return failure(CauseCode.RESULTS_INVALID, unreported.getMessage(), report.evidence());
        } catch (InvalidJUnitReportException invalid) {
            return failure(CauseCode.RESULTS_INVALID, report.evidence());
        }
    }

    private static AgentResult unfinished(List<SuiteSpec> suites, SuiteState state, Evidence evidence) {
        return AgentResult.completed(new NormalizedResult(new Compilation(CompilationState.OK),
                suites.stream().map(suite -> new NormalizedSuite(suite.id(), state, List.of())).toList(),
                List.of()), evidence);
    }

    private static AgentResult failure(CauseCode code, Evidence evidence) {
        return failure(code, "the Spring execution did not produce valid grading evidence", evidence);
    }

    private static AgentResult failure(CauseCode code, String detail, Evidence evidence) {
        return AgentResult.infraError(Cause.of(code, detail), evidence);
    }
}
