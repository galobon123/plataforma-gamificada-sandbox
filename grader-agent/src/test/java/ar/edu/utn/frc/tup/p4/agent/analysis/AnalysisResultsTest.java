package ar.edu.utn.frc.tup.p4.agent.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** PMD reports come out of the student's container: parsed as hostile input. */
class AnalysisResultsTest {

    private static byte[] fixture(String name) throws IOException {
        try (var in = AnalysisResultsTest.class.getResourceAsStream("/analysis/" + name)) {
            return in.readAllBytes();
        }
    }

    private static AnalysisResult analyse(String name, int filesAnalysed) throws IOException {
        return AnalysisResults.from(fixture(name), filesAnalysed);
    }

    private static void assertError(AnalysisResult result, CauseCode code) {
        assertThat(result.outcome()).isEqualTo(AnalysisOutcome.ERROR);
        assertThat(result.scoreRatio()).isNull();
        assertThat(result.findings()).isEmpty();
        assertThat(result.failure().code()).isEqualTo(code);
    }

    @Test
    void aCleanReportScoresOneWithNoEvidence() throws IOException {
        AnalysisResult result = analyse("clean.xml", 4);

        assertThat(result.outcome()).isEqualTo(AnalysisOutcome.GRADED);
        assertThat(result.scoreRatio()).isEqualByComparingTo("1.0000");
        assertThat(result.scoreRatio().scale()).isEqualTo(4);
        assertThat(result.findings()).isEmpty();
        assertThat(result.failure()).isNull();
        assertThat(result.toolVersion()).isEqualTo("7.7.0");
    }

    @Test
    void oneGodClassInFourFilesScoresThreeQuarters() throws IOException {
        AnalysisResult result = analyse("one-god-class.xml", 4);

        assertThat(result.scoreRatio()).isEqualByComparingTo("0.7500");
        assertThat(result.toolVersion()).isEqualTo("7.7.0");
        assertThat(result.rules()).containsExactly("GodClass");
        assertThat(result.findings()).containsExactly(new Finding(
                "src/Big.java", "Big", "GodClass", 1, 120, "The God Class rule detected Big", false));
    }

    @Test
    void severalFindingsInOneFileCountTheFileOnce() throws IOException {
        AnalysisResult result = analyse("same-file-twice.xml", 4);

        assertThat(result.scoreRatio()).isEqualByComparingTo("0.7500");
        assertThat(result.findings()).hasSize(2);
        assertThat(result.rules()).containsExactly("GodClass", "TooManyMethods");
    }

    @Test
    void aSuppressedViolationStillCountsAndIsMarked() throws IOException {
        AnalysisResult result = analyse("suppressed.xml", 2);

        assertThat(result.scoreRatio()).isEqualByComparingTo("0.5000");
        assertThat(result.findings()).extracting(Finding::suppressed).containsExactly(true);
    }

    @Test
    void aRealPmd710CleanReportScoresOne() throws IOException {
        AnalysisResult result = analyse("real-pmd-7.10-clean.xml", 1);

        assertThat(result.scoreRatio()).isEqualByComparingTo("1.0000");
        assertThat(result.toolVersion()).isEqualTo("7.10.0");
        assertThat(result.findings()).isEmpty();
    }

    @Test
    void aRealPmd710GodClassReportListsTheThreeRules() throws IOException {
        AnalysisResult result = analyse("real-pmd-7.10-godclass.xml", 1);

        assertThat(result.outcome()).isEqualTo(AnalysisOutcome.GRADED);
        assertThat(result.scoreRatio()).isEqualByComparingTo("0.0000");
        assertThat(result.toolVersion()).isEqualTo("7.10.0");
        assertThat(result.rules()).containsExactly("ExcessiveClassLength", "GodClass", "TooManyMethods");
        assertThat(result.findings()).extracting(Finding::className).containsOnly("Report");
        assertThat(result.findings()).extracting(Finding::suppressed).containsOnly(false);
        assertThat(result.findings()).extracting(Finding::file).containsOnly("/input/Report.java");
        assertThat(result.findings()).filteredOn(f -> "GodClass".equals(f.rule()))
                .extracting(Finding::message).containsExactly("Possible God Class (WMC=168, ATFD=98, TCC=28.571%)");
    }

    @Test
    void aRealPmd710ReportOfSuppressedViolationsStillCountsEveryFile() throws IOException {
        AnalysisResult result = analyse("real-pmd-7.10-suppressed.xml", 2);

        assertThat(result.outcome()).isEqualTo(AnalysisOutcome.GRADED);
        assertThat(result.scoreRatio()).isEqualByComparingTo("0.0000");
        assertThat(result.findings()).hasSize(6);
        assertThat(result.findings()).extracting(Finding::suppressed).containsOnly(true);
        assertThat(result.findings()).extracting(Finding::file)
                .containsOnly("/input/Ledger.java", "/input/Report.java");
        // PMD does not say which rule, class or line a suppressed violation was: only the message.
        assertThat(result.findings()).extracting(Finding::message).contains("The class body has more than 100 lines");
        assertThat(result.rules()).isEmpty();
    }

    @Test
    void roundsHalfUpToFourDecimals() throws IOException {
        assertThat(analyse("one-god-class.xml", 3).scoreRatio()).isEqualByComparingTo("0.6667");
    }

    @Test
    void aProcessingErrorIsATechnicalFailure() throws IOException {
        AnalysisResult result = analyse("processing-error.xml", 2);

        assertError(result, CauseCode.RUNNER_FAILED);
        assertThat(result.failure().retryable()).isTrue();
    }

    @Test
    void aConfigurationErrorIsATechnicalFailure() throws IOException {
        assertError(analyse("config-error.xml", 2), CauseCode.RUNNER_FAILED);
    }

    @Test
    void malformedXmlIsInvalid() throws IOException {
        AnalysisResult result = analyse("malformed.xml", 2);

        assertError(result, CauseCode.RESULTS_INVALID);
        assertThat(result.failure().retryable()).isFalse();
    }

    @Test
    void aDoctypeIsRejectedWithoutResolvingTheEntity() throws IOException {
        AnalysisResult result = analyse("doctype-entity.xml", 2);

        assertError(result, CauseCode.RESULTS_INVALID);
        assertThat(result.failure().cause()).doesNotContain("root:");
    }

    @Test
    void anUnexpectedRootIsInvalid() throws IOException {
        assertError(analyse("wrong-root.xml", 2), CauseCode.RESULTS_INVALID);
    }

    @Test
    void emptyInputIsInvalid() {
        assertError(AnalysisResults.from(new byte[0], 2), CauseCode.RESULTS_INVALID);
    }

    @Test
    void zeroFilesAnalysedIsNotGradeable() throws IOException {
        assertError(analyse("clean.xml", 0), CauseCode.RESULTS_INVALID);
    }

    @Test
    void moreFilesWithFindingsThanAnalysedIsInvalid() throws IOException {
        assertError(analyse("same-file-twice.xml", 0), CauseCode.RESULTS_INVALID);
        String twoFiles = "<pmd version=\"7\"><file name=\"a\">" + violation() + "</file>"
                + "<file name=\"b\">" + violation() + "</file></pmd>";

        assertError(AnalysisResults.from(twoFiles.getBytes(StandardCharsets.UTF_8), 1), CauseCode.RESULTS_INVALID);
    }

    @Test
    void manyFindingsParseFine() {
        byte[] report = reportWith(PmdReportParser.MAX_FINDINGS);

        AnalysisResult result = AnalysisResults.from(report, 1);

        assertThat(result.outcome()).isEqualTo(AnalysisOutcome.GRADED);
        assertThat(result.findings()).hasSize(PmdReportParser.MAX_FINDINGS);
        assertThat(result.scoreRatio()).isEqualTo(new BigDecimal("0.0000"));
    }

    @Test
    void oneFindingOverTheLimitIsRefused() {
        byte[] report = reportWith(PmdReportParser.MAX_FINDINGS + 1);

        assertError(AnalysisResults.from(report, 1), CauseCode.RESULTS_TOO_LARGE);
    }

    @Test
    void aReportOverTheByteLimitIsRefused() {
        byte[] huge = new byte[PmdReportParser.MAX_BYTES + 1];

        assertError(AnalysisResults.from(huge, 1), CauseCode.RESULTS_TOO_LARGE);
    }

    @Test
    void aLongMessageIsCut() {
        String text = "x".repeat(PmdReportParser.MAX_MESSAGE * 2);
        String xml = "<pmd version=\"7\"><file name=\"a\"><violation beginline=\"1\" endline=\"2\" rule=\"R\">"
                + text + "</violation></file></pmd>";

        AnalysisResult result = AnalysisResults.from(xml.getBytes(StandardCharsets.UTF_8), 1);

        assertThat(List.copyOf(result.findings()).get(0).message()).hasSize(PmdReportParser.MAX_MESSAGE);
    }

    private static String violation() {
        return "<violation beginline=\"1\" endline=\"2\" rule=\"GodClass\" class=\"C\">m</violation>";
    }

    private static byte[] reportWith(int violations) {
        StringBuilder xml = new StringBuilder("<pmd version=\"7.7.0\"><file name=\"a\">");
        xml.append(violation().repeat(violations)).append("</file></pmd>");
        return xml.toString().getBytes(StandardCharsets.UTF_8);
    }
}
