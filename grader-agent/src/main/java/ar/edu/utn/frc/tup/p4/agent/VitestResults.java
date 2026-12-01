package ar.edu.utn.frc.tup.p4.agent;

import ar.edu.utn.frc.tup.p4.agent.manifest.VitestSuite;
import ar.edu.utn.frc.tup.p4.agent.normalize.InvalidVitestReportException;
import ar.edu.utn.frc.tup.p4.agent.normalize.VitestNormalizer;
import ar.edu.utn.frc.tup.p4.agent.result.AgentResult;
import ar.edu.utn.frc.tup.p4.agent.result.Cause;
import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import ar.edu.utn.frc.tup.p4.agent.result.Evidence;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedResult;
import ar.edu.utn.frc.tup.p4.agent.result.SuiteState;
import ar.edu.utn.frc.tup.p4.agent.run.RunException;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerRun;
import ar.edu.utn.frc.tup.p4.agent.run.SupervisedJob.RuntimeKind;
import ar.edu.utn.frc.tup.p4.agent.run.SupervisedReport;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * From a container that ran behind the layer 1 supervisor to the result the agent publishes: the same answers as the
 * Java runner gives for the same situations (a student who ran out of time or memory is graded, a failure of ours is an
 * {@code INFRA_ERROR}), read from the envelope instead of {@code results.json}.
 */
final class VitestResults {

    /** What a result name of the supervisor looks like; anything else is not quoted. */
    private static final Pattern RESULT_NAME = Pattern.compile("[A-Z0-9_]{1,32}");
    /** The line node --check prints for a file that does not parse. */
    private static final Pattern SYNTAX_ERROR_LINE = Pattern.compile("^SyntaxError: ", Pattern.MULTILINE);
    /** Tool exit code the runner script leaves when the syntax check of the student files fails. */
    private static final int SYNTAX_ERROR_EXIT = 1;
    /** Reserved runner exit code for TypeScript diagnostics before Vitest starts. */
    private static final int TYPESCRIPT_COMPILE_ERROR_EXIT = 86;

    /** Reads the report of Vitest. */
    private final VitestNormalizer normalizer;

    /** Creates the reader of the results. */
    VitestResults() {
        this.normalizer = new VitestNormalizer();
    }

    /**
     * Builds the result, before it is fitted to the cap.
     *
     * @param run    how the container ended and what it wrote
     * @param nonce  the nonce that frames the envelope
     * @param suites the suites of the manifest
     * @return the result
     */
    AgentResult build(RunnerRun run, String nonce, List<VitestSuite> suites) {
        // The raw output is the envelope with the reports in base64: only its error stream is evidence of ours.
        Evidence raw = new Evidence("", run.evidence().stderr(), run.evidence().truncated());
        return switch (run.outcome()) {
            case RunnerOutcome.TimedOut timedOut -> AgentResult.infraError(
                    Cause.of(CauseCode.WALL_CLOCK_EXCEEDED, "container wall clock exceeded"), raw);
            case RunnerOutcome.OomKilled oomKilled -> AgentResult.oom(raw);
            case RunnerOutcome.Exited exited -> fromEnvelope(run, nonce, suites, raw);
        };
    }

    private AgentResult fromEnvelope(RunnerRun run, String nonce, List<VitestSuite> suites, Evidence raw) {
        SupervisedReport report;
        try {
            report = SupervisedReport.parse(run.evidence().stdout(), nonce, RuntimeKind.VITEST.reportName());
        } catch (RunException e) {
            return AgentResult.infraError(Cause.of(CauseCode.RUNNER_FAILED, e.getMessage()), raw);
        }
        Evidence student = report.evidence();
        return switch (report.result()) {
            case "FINISHED" -> finished(report, suites, student);
            case "WALL_LIMIT", "CPU_LIMIT" -> AgentResult.completed(
                    normalizer.unfinished(suites, SuiteState.TIMEOUT), student);
            case "OUT_OF_MEMORY" -> AgentResult.completed(normalizer.unfinished(suites, SuiteState.OOM), student);
            case "LAYER1_TIMEOUT", "COMPILE_TIMEOUT" -> AgentResult.infraError(
                    Cause.of(CauseCode.WALL_CLOCK_EXCEEDED, "supervisor clock exceeded: " + name(report)), student);
            default -> AgentResult.infraError(
                    Cause.of(CauseCode.RUNNER_FAILED, "the supervisor ended with " + name(report)), student);
        };
    }

    private AgentResult finished(SupervisedReport report, List<VitestSuite> suites, Evidence student) {
        Optional<byte[]> junit = report.junitXml();
        // A zero-byte junit.xml is what Vitest leaves when the student's code ends the process before the report is
        // written, so it proves as little as no report at all.
        if (junit.isEmpty() || junit.get().length == 0) {
            return withoutReport(report, student);
        }
        try {
            Optional<NormalizedResult> normalized = normalizer.normalize(junit.get(), suites);
            // A failed import is a reported failed testcase even when a name selector picks no test. A successful
            // process with no selected testcase cannot be graded from a report about an unrelated file.
            boolean hasSelectedTests = normalized.isPresent() && !normalized.get().tests().isEmpty();
            boolean hasReportedFailure = normalized.isPresent() && Integer.valueOf(1).equals(report.toolExitCode());
            return hasSelectedTests || hasReportedFailure
                    ? AgentResult.completed(normalized.get(), student) : missing(student);
        } catch (InvalidVitestReportException e) {
            return AgentResult.infraError(Cause.of(CauseCode.RESULTS_INVALID, e.getMessage()), student);
        }
    }

    // Vitest creates junit.xml as soon as it starts, even when it finds no test, so a run with no report at all stopped
    // before Vitest: the syntax check of the first phase, or a failure of ours. Only the first is a grade, and it is
    // told apart by what node --check prints (a SyntaxError line); anything else is not charged to the student.
    private AgentResult withoutReport(SupervisedReport report, Evidence student) {
        if (report.toolExitCode() != null && report.toolExitCode() == TYPESCRIPT_COMPILE_ERROR_EXIT
                && student.stderr().contains("TypeScript compilation failed")) {
            return AgentResult.completed(normalizer.notRunnable("the TypeScript files failed type checking"), student);
        }
        boolean exitedOne = report.toolExitCode() != null && report.toolExitCode() == SYNTAX_ERROR_EXIT;
        if (exitedOne && SYNTAX_ERROR_LINE.matcher(student.stderr()).find()) {
            return AgentResult.completed(normalizer.notRunnable("the JavaScript files have a syntax error"), student);
        }
        return missing(student);
    }

    private static AgentResult missing(Evidence student) {
        return AgentResult.infraError(Cause.of(CauseCode.RESULTS_MISSING, "the run left no test report"), student);
    }

    private static String name(SupervisedReport report) {
        return RESULT_NAME.matcher(report.result()).matches() ? report.result() : "an unknown result";
    }
}
