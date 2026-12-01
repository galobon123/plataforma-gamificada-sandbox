package ar.edu.utn.frc.tup.p4.agent.analysis;

import ar.edu.utn.frc.tup.p4.agent.RunnerOutcome;
import ar.edu.utn.frc.tup.p4.agent.read.ResultsFile;
import ar.edu.utn.frc.tup.p4.agent.read.ResultsFileException;
import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import ar.edu.utn.frc.tup.p4.agent.run.AnalysisJob;
import ar.edu.utn.frc.tup.p4.agent.run.AnalysisRunner;
import ar.edu.utn.frc.tup.p4.agent.run.AnalysisSettings;
import ar.edu.utn.frc.tup.p4.agent.run.RunException;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerRun;
import ar.edu.utn.frc.tup.p4.agent.run.SourceArchive;
import ar.edu.utn.frc.tup.p4.agent.run.SourceArchive.PreparedInput;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;

/**
 * Entry point of the PMD analysis path: runs the analysis image over a student project and returns the stable result.
 * Every tool, container or report problem is an {@link AnalysisOutcome#ERROR} with no score; nothing here is a grade of
 * zero.
 */
public final class PmdAnalysis {

    /** Name of the summary the image writes. */
    static final String SUMMARY_FILE = "analysis-summary.json";
    /** Name of PMD's report in the output folder. */
    static final String REPORT_FILE = "pmd-report.xml";
    /** Exit code of the image for tool_status ok. */
    private static final int EXIT_OK = 0;
    /** Exit code of the image for tool_status error. */
    private static final int EXIT_ERROR = 1;
    /** Image error code for a submission without Java sources: the analysis does not apply. */
    private static final String NO_JAVA_SOURCES = "no_java_sources";

    /** Runs the container. */
    private final AnalysisRunner runner;

    /**
     * Creates the entry point.
     *
     * @param containers runs the analysis image, a {@code RunnerContainer} in production
     */
    public PmdAnalysis(AnalysisRunner containers) {
        this.runner = containers;
    }

    /**
     * Lays out the student archive under the work directory, runs the analysis and deletes the folders.
     *
     * @param workDir   folder with the same path on the host and in the agent, see {@link SourceArchive}
     * @param sourceTar the student {@code source.tar}, plain or gzip
     * @param settings  image, limits and tool parameters
     * @return GRADED with the score and evidence, or ERROR with the failure
     */
    public AnalysisResult analyse(Path workDir, InputStream sourceTar, AnalysisSettings settings) {
        try (PreparedInput input = SourceArchive.open(workDir)) {
            SourceArchive.fill(input, sourceTar);
            return analyse(new AnalysisJob(settings, input.inputDir(), input.outputDir()));
        } catch (RunException e) {
            return error(CauseCode.SOURCE_ARCHIVE_REJECTED, "the student archive could not be prepared", false);
        }
    }

    /**
     * Runs the analysis over folders that are already prepared.
     *
     * @param job what to run
     * @return GRADED with the score and evidence, or ERROR with the failure
     */
    public AnalysisResult analyse(AnalysisJob job) {
        RunnerRun run;
        try {
            run = runner.runAnalysis(job);
        } catch (RunException e) {
            return error(CauseCode.RUNNER_UNAVAILABLE, "the analysis container could not be run", true);
        }
        return switch (run.outcome()) {
            case RunnerOutcome.TimedOut timedOut -> error(CauseCode.WALL_CLOCK_EXCEEDED,
                    "analysis container wall clock exceeded", true);
            case RunnerOutcome.OomKilled oomKilled -> error(CauseCode.RUNNER_FAILED,
                    "analysis container ran out of memory", false);
            case RunnerOutcome.Exited exited -> fromOutput(job, exited.exitCode());
        };
    }

    private AnalysisResult fromOutput(AnalysisJob job, int exitCode) {
        if (exitCode != EXIT_OK && exitCode != EXIT_ERROR) {
            return error(CauseCode.RUNNER_FAILED, "the analysis image exited with code " + exitCode, true);
        }
        AnalysisSettings settings = job.settings();
        Path output = job.outputDir();
        AnalysisSummary summary;
        try {
            summary = AnalysisSummary.parse(ResultsFile.read(output, SUMMARY_FILE, AnalysisSummary.MAX_BYTES),
                    settings.maxMethods(), settings.maxClassLines());
        } catch (ResultsFileException e) {
            return fileError(e);
        } catch (AnalysisSummaryException e) {
            return error(e.code(), e.getMessage(), false);
        }
        if (summary.ok() != (exitCode == EXIT_OK)) {
            return error(CauseCode.RESULTS_INVALID, "the exit code of the analysis image contradicts its summary", false);
        }
        if (!summary.ok()) {
            if (NO_JAVA_SOURCES.equals(summary.error())) {
                return notApplicable();
            }
            return result(ImageErrors.failure(summary.error()));
        }
        try {
            return AnalysisResults.from(ResultsFile.read(output, REPORT_FILE, PmdReportParser.MAX_BYTES),
                    summary.filesAnalysed());
        } catch (ResultsFileException e) {
            return fileError(e);
        }
    }

    // A file that is not there or cannot be read may be a passing problem of the host; a wrong kind or size is the image's.
    private static AnalysisResult fileError(ResultsFileException e) {
        boolean transientProblem = e.code() == CauseCode.RESULTS_MISSING || e.code() == CauseCode.RESULTS_UNREADABLE;
        return error(e.code(), e.getMessage(), transientProblem);
    }

    private static AnalysisResult error(CauseCode code, String cause, boolean retryable) {
        return result(new AnalysisFailure(code, cause, retryable));
    }

    private static AnalysisResult result(AnalysisFailure failure) {
        return new AnalysisResult(AnalysisOutcome.ERROR, null, List.of(), null, List.of(), failure);
    }

    private static AnalysisResult notApplicable() {
        return new AnalysisResult(AnalysisOutcome.NOT_APPLICABLE, null, List.of(), null, List.of(), null);
    }
}
