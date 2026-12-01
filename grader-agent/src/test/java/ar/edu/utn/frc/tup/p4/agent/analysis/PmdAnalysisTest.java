package ar.edu.utn.frc.tup.p4.agent.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.agent.RunnerOutcome;
import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import ar.edu.utn.frc.tup.p4.agent.result.Evidence;
import ar.edu.utn.frc.tup.p4.agent.run.AnalysisJob;
import ar.edu.utn.frc.tup.p4.agent.run.AnalysisRunner;
import ar.edu.utn.frc.tup.p4.agent.run.AnalysisSettings;
import ar.edu.utn.frc.tup.p4.agent.run.RunException;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerLimits;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerRun;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** From the container's output folder to a stable result; every tool failure is a technical failure, never a grade. */
class PmdAnalysisTest {

    private static final Evidence NO_OUTPUT = new Evidence("", "", false);
    private static final String IMAGE = "sandbox-java21-pmd:dev";

    @TempDir
    Path dir;

    private static String summary(String status, String error, int files, String exit) {
        return "{\"tool_status\":\"" + status + "\",\"error\":" + (error == null ? "null" : "\"" + error + "\"")
                + ",\"error_detail\":null,\"files_analysed\":" + files + ",\"pmd_exit_code\":" + exit
                + ",\"pmd_version\":\"7.10.0\",\"max_methods\":20,\"max_class_lines\":300}";
    }

    private static byte[] fixture(String name) throws IOException {
        try (var in = PmdAnalysisTest.class.getResourceAsStream("/analysis/" + name)) {
            return in.readAllBytes();
        }
    }

    private AnalysisJob job() throws IOException {
        Path input = Files.createDirectories(dir.resolve("input"));
        Path output = Files.createDirectories(dir.resolve("output"));
        return new AnalysisJob(new AnalysisSettings(IMAGE, new RunnerLimits(1, 512, 128, 20), 20, 300, "t"), input, output);
    }

    /** Runs the analysis against a container that leaves {@code output} behind and ends as {@code outcome}. */
    private AnalysisResult analyse(RunnerOutcome outcome, Consumer<Path> output) throws IOException {
        AnalysisRunner runner = job -> {
            output.accept(job.outputDir());
            return new RunnerRun(outcome, NO_OUTPUT);
        };
        return new PmdAnalysis(runner).analyse(job());
    }

    private static Consumer<Path> writes(String summary, byte[] report) {
        return out -> {
            try {
                Files.writeString(out.resolve("analysis-summary.json"), summary, StandardCharsets.UTF_8);
                if (report != null) {
                    Files.write(out.resolve("pmd-report.xml"), report);
                }
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        };
    }

    private static void assertFailure(AnalysisResult result, CauseCode code, boolean retryable) {
        assertThat(result.outcome()).isEqualTo(AnalysisOutcome.ERROR);
        assertThat(result.scoreRatio()).isNull();
        assertThat(result.findings()).isEmpty();
        assertThat(result.failure().code()).isEqualTo(code);
        assertThat(result.failure().retryable()).isEqualTo(retryable);
    }

    @Test
    void aCleanDeliveryScoresOneWithNoFindings() throws IOException {
        AnalysisResult result = analyse(new RunnerOutcome.Exited(0),
                writes(summary("ok", null, 3, "0"), fixture("real-pmd-7.10-clean.xml")));

        assertThat(result.outcome()).isEqualTo(AnalysisOutcome.GRADED);
        assertThat(result.scoreRatio()).isEqualByComparingTo("1.0000");
        assertThat(result.findings()).isEmpty();
        assertThat(result.toolVersion()).isEqualTo("7.10.0");
    }

    @Test
    void aGodClassLowersTheRatioAndIsListed() throws IOException {
        AnalysisResult result = analyse(new RunnerOutcome.Exited(0),
                writes(summary("ok", null, 1, "4"), fixture("real-pmd-7.10-godclass.xml")));

        assertThat(result.outcome()).isEqualTo(AnalysisOutcome.GRADED);
        assertThat(result.scoreRatio()).isEqualByComparingTo("0.0000");
        assertThat(result.rules()).contains("GodClass");
    }

    @Test
    void suppressedViolationsStillCount() throws IOException {
        AnalysisResult result = analyse(new RunnerOutcome.Exited(0),
                writes(summary("ok", null, 2, "0"), fixture("real-pmd-7.10-suppressed.xml")));

        assertThat(result.outcome()).isEqualTo(AnalysisOutcome.GRADED);
        assertThat(result.scoreRatio()).isLessThan(java.math.BigDecimal.ONE);
        assertThat(result.findings()).isNotEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "invalid_arguments,    runner_failed,       false",
        "unsupported_file_name,runner_failed,       false",
        "pmd_processing_errors,runner_failed,       false",
        "pmd_out_of_memory,    runner_failed,       false",
        "pmd_killed,           runner_failed,       false",
        "pmd_timeout,          wall_clock_exceeded, true",
        "pmd_failed,           runner_failed,       true",
    })
    void everyImageErrorCodeIsATechnicalFailureWithAStableCause(String imageError, String code, boolean retryable)
            throws IOException {
        AnalysisResult result = analyse(new RunnerOutcome.Exited(1),
                writes(summary("error", imageError, 1, "null"), null));

        assertFailure(result, codeOf(code), retryable);
        assertThat(result.failure().cause()).contains(imageError);
    }

    @Test
    void noJavaSourcesReportsNotApplicableOutcome() throws IOException {
        AnalysisResult result = analyse(new RunnerOutcome.Exited(1),
                writes(summary("error", "no_java_sources", 0, "null"), null));

        assertThat(result.outcome()).isEqualTo(AnalysisOutcome.NOT_APPLICABLE);
        assertThat(result.scoreRatio()).isNull();
        assertThat(result.findings()).isEmpty();
        assertThat(result.failure()).isNull();
    }

    private static CauseCode codeOf(String wire) {
        for (CauseCode code : CauseCode.values()) {
            if (code.wire().equals(wire)) {
                return code;
            }
        }
        throw new IllegalArgumentException(wire);
    }

    @Test
    void anImageErrorCodeThisAgentDoesNotKnowIsNotRetriedBlindly() throws IOException {
        AnalysisResult result = analyse(new RunnerOutcome.Exited(1),
                writes(summary("error", "something_new", 1, "null"), null));

        assertFailure(result, CauseCode.RESULTS_INVALID, false);
    }

    @Test
    void aContainerKilledAtTheDeadlineIsAWallClockFailure() throws IOException {
        assertFailure(analyse(new RunnerOutcome.TimedOut(), out -> { }), CauseCode.WALL_CLOCK_EXCEEDED, true);
    }

    @Test
    void aContainerKilledByMemoryIsARunnerFailureThatIsNotRetried() throws IOException {
        assertFailure(analyse(new RunnerOutcome.OomKilled(), out -> { }), CauseCode.RUNNER_FAILED, false);
    }

    @Test
    void aMissingSummaryIsRetryable() throws IOException {
        assertFailure(analyse(new RunnerOutcome.Exited(0), out -> { }), CauseCode.RESULTS_MISSING, true);
    }

    @Test
    void anExitCodeTheImageNeverUsesIsARunnerFailure() throws IOException {
        assertFailure(analyse(new RunnerOutcome.Exited(3), out -> { }), CauseCode.RUNNER_FAILED, true);
        assertFailure(analyse(new RunnerOutcome.Exited(137), writes(summary("ok", null, 1, "0"),
                fixture("real-pmd-7.10-clean.xml"))), CauseCode.RUNNER_FAILED, true);
    }

    @Test
    void anUnparseableSummaryIsInvalid() throws IOException {
        assertFailure(analyse(new RunnerOutcome.Exited(0), writes("{ nope", null)), CauseCode.RESULTS_INVALID, false);
    }

    @Test
    void anOversizedSummaryIsRefused() throws IOException {
        assertFailure(analyse(new RunnerOutcome.Exited(0), writes(" ".repeat(10_000), null)),
                CauseCode.RESULTS_TOO_LARGE, false);
    }

    @Test
    void theExitCodeMustAgreeWithTheSummary() throws IOException {
        byte[] clean = fixture("real-pmd-7.10-clean.xml");

        assertFailure(analyse(new RunnerOutcome.Exited(1), writes(summary("ok", null, 1, "0"), clean)),
                CauseCode.RESULTS_INVALID, false);
        assertFailure(analyse(new RunnerOutcome.Exited(0), writes(summary("error", "pmd_failed", 1, "1"), null)),
                CauseCode.RESULTS_INVALID, false);
    }

    @Test
    void anOkSummaryWithoutReportIsInvalidNeverAGrade() throws IOException {
        assertFailure(analyse(new RunnerOutcome.Exited(0), writes(summary("ok", null, 2, "0"), null)),
                CauseCode.RESULTS_MISSING, true);
    }

    @Test
    void anInvalidReportIsATechnicalFailure() throws IOException {
        assertFailure(analyse(new RunnerOutcome.Exited(0),
                writes(summary("ok", null, 2, "0"), fixture("malformed.xml"))), CauseCode.RESULTS_INVALID, false);
    }

    @Test
    void zeroFilesAnalysedIsATechnicalFailureEvenWithAnOkSummary() throws IOException {
        assertFailure(analyse(new RunnerOutcome.Exited(0),
                writes(summary("ok", null, 0, "0"), fixture("real-pmd-7.10-clean.xml"))), CauseCode.RESULTS_INVALID, false);
    }

    @Test
    void aDaemonFailureIsRetryable() throws IOException {
        AnalysisRunner broken = job -> {
            throw new RunException("docker daemon call failed: create");
        };

        assertFailure(new PmdAnalysis(broken).analyse(job()), CauseCode.RUNNER_UNAVAILABLE, true);
    }
}
