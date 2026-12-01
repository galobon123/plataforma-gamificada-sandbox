package ar.edu.utn.frc.tup.p4.agent.analysis;

import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import java.util.List;

/** Entry point: PMD report bytes plus files analysed in, a stable result out. */
public final class AnalysisResults {

    private AnalysisResults() {
    }

    /**
     * Builds the result; never throws for bad input and never scores an error.
     *
     * @param reportXml     the PMD XML report as the container left it
     * @param filesAnalysed number of files the tool analysed (the report lists only files with findings)
     * @return GRADED with a score, or ERROR with a failure
     */
    public static AnalysisResult from(byte[] reportXml, int filesAnalysed) {
        if (filesAnalysed <= 0) {
            return error(CauseCode.RESULTS_INVALID, "no files were analysed", false);
        }
        PmdReport report;
        try {
            report = PmdReportParser.parse(reportXml);
        } catch (PmdReportException e) {
            return error(e.code(), e.getMessage(), false);
        }
        if (report.toolErrors() > 0) {
            return error(CauseCode.RUNNER_FAILED, "PMD reported " + report.toolErrors() + " processing errors", true);
        }
        long withFindings = report.filesWithFindings();
        if (withFindings > filesAnalysed) {
            return error(CauseCode.RESULTS_INVALID, "report lists more files than were analysed", false);
        }
        List<String> rules = report.findings().stream().map(Finding::rule).filter(r -> !r.isEmpty()).distinct().sorted().toList();
        return new AnalysisResult(AnalysisOutcome.GRADED, ProvisionalScoring.scoreRatio(filesAnalysed, withFindings),
                report.findings(), report.version(), rules, null);
    }

    private static AnalysisResult error(CauseCode code, String cause, boolean retryable) {
        return new AnalysisResult(AnalysisOutcome.ERROR, null, List.of(), null, List.of(),
                new AnalysisFailure(code, cause, retryable));
    }
}
