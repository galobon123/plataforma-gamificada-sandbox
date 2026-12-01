package ar.edu.utn.frc.tup.p4.agent.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** analysis-summary.json is written inside the student's container: strict reading, no partial data. */
class AnalysisSummaryTest {

    private static final String OK = "{\"tool_status\":\"ok\",\"error\":null,\"error_detail\":null,\"files_analysed\":2,"
            + "\"pmd_exit_code\":4,\"pmd_version\":\"7.10.0\",\"max_methods\":20,\"max_class_lines\":300}";

    private static AnalysisSummary parse(String json) throws AnalysisSummaryException {
        return AnalysisSummary.parse(json.getBytes(StandardCharsets.UTF_8), 20, 300);
    }

    @Test
    void anOkSummaryIsRead() throws Exception {
        AnalysisSummary summary = parse(OK);

        assertThat(summary.ok()).isTrue();
        assertThat(summary.error()).isNull();
        assertThat(summary.filesAnalysed()).isEqualTo(2);
        assertThat(summary.pmdExitCode()).isEqualTo(4);
        assertThat(summary.pmdVersion()).isEqualTo("7.10.0");
    }

    @Test
    void anErrorSummaryKeepsTheImageCodeAndDetail() throws Exception {
        AnalysisSummary summary = parse("{\"tool_status\":\"error\",\"error\":\"pmd_timeout\",\"error_detail\":\"PMD exceeded\","
                + "\"files_analysed\":1,\"pmd_exit_code\":null,\"pmd_version\":\"7.10.0\",\"max_methods\":20,\"max_class_lines\":300}");

        assertThat(summary.ok()).isFalse();
        assertThat(summary.error()).isEqualTo("pmd_timeout");
        assertThat(summary.errorDetail()).isEqualTo("PMD exceeded");
        assertThat(summary.pmdExitCode()).isNull();
    }

    @Test
    void invalidArgumentsEchoNullLimitsAndStillParse() throws Exception {
        AnalysisSummary summary = parse("{\"tool_status\":\"error\",\"error\":\"invalid_arguments\",\"error_detail\":\"x\","
                + "\"files_analysed\":0,\"pmd_exit_code\":null,\"pmd_version\":\"7.10.0\",\"max_methods\":null,\"max_class_lines\":null}");

        assertThat(summary.error()).isEqualTo("invalid_arguments");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "",
        "not json",
        "[]",
        "{}",
        "{} {}",
        // unknown field
        "{\"tool_status\":\"ok\",\"error\":null,\"error_detail\":null,\"files_analysed\":2,\"pmd_exit_code\":4,"
            + "\"pmd_version\":\"7.10.0\",\"max_methods\":20,\"max_class_lines\":300,\"extra\":1}",
        // missing field
        "{\"tool_status\":\"ok\",\"error\":null,\"error_detail\":null,\"files_analysed\":2,\"pmd_exit_code\":4,"
            + "\"pmd_version\":\"7.10.0\",\"max_methods\":20}",
        // duplicate key
        "{\"tool_status\":\"ok\",\"tool_status\":\"ok\",\"error\":null,\"error_detail\":null,\"files_analysed\":2,"
            + "\"pmd_exit_code\":4,\"pmd_version\":\"7.10.0\",\"max_methods\":20,\"max_class_lines\":300}",
        // wrong types
        "{\"tool_status\":\"ok\",\"error\":null,\"error_detail\":null,\"files_analysed\":\"2\",\"pmd_exit_code\":4,"
            + "\"pmd_version\":\"7.10.0\",\"max_methods\":20,\"max_class_lines\":300}",
        "{\"tool_status\":\"ok\",\"error\":null,\"error_detail\":null,\"files_analysed\":2.5,\"pmd_exit_code\":4,"
            + "\"pmd_version\":\"7.10.0\",\"max_methods\":20,\"max_class_lines\":300}",
        "{\"tool_status\":true,\"error\":null,\"error_detail\":null,\"files_analysed\":2,\"pmd_exit_code\":4,"
            + "\"pmd_version\":\"7.10.0\",\"max_methods\":20,\"max_class_lines\":300}",
        // unknown status
        "{\"tool_status\":\"maybe\",\"error\":null,\"error_detail\":null,\"files_analysed\":2,\"pmd_exit_code\":4,"
            + "\"pmd_version\":\"7.10.0\",\"max_methods\":20,\"max_class_lines\":300}",
        // negative count
        "{\"tool_status\":\"ok\",\"error\":null,\"error_detail\":null,\"files_analysed\":-1,\"pmd_exit_code\":4,"
            + "\"pmd_version\":\"7.10.0\",\"max_methods\":20,\"max_class_lines\":300}",
        // ok with an error code, error without one
        "{\"tool_status\":\"ok\",\"error\":\"pmd_failed\",\"error_detail\":null,\"files_analysed\":2,\"pmd_exit_code\":4,"
            + "\"pmd_version\":\"7.10.0\",\"max_methods\":20,\"max_class_lines\":300}",
        "{\"tool_status\":\"error\",\"error\":null,\"error_detail\":null,\"files_analysed\":2,\"pmd_exit_code\":null,"
            + "\"pmd_version\":\"7.10.0\",\"max_methods\":20,\"max_class_lines\":300}",
        // ok but PMD did not exit 0 or 4
        "{\"tool_status\":\"ok\",\"error\":null,\"error_detail\":null,\"files_analysed\":2,\"pmd_exit_code\":5,"
            + "\"pmd_version\":\"7.10.0\",\"max_methods\":20,\"max_class_lines\":300}",
        "{\"tool_status\":\"ok\",\"error\":null,\"error_detail\":null,\"files_analysed\":2,\"pmd_exit_code\":null,"
            + "\"pmd_version\":\"7.10.0\",\"max_methods\":20,\"max_class_lines\":300}",
        // the limits echoed are not the ones requested
        "{\"tool_status\":\"ok\",\"error\":null,\"error_detail\":null,\"files_analysed\":2,\"pmd_exit_code\":4,"
            + "\"pmd_version\":\"7.10.0\",\"max_methods\":21,\"max_class_lines\":300}",
    })
    void anythingUnexpectedInvalidatesTheWholeSummary(String json) {
        assertThatThrownBy(() -> parse(json))
                .isInstanceOf(AnalysisSummaryException.class)
                .satisfies(e -> assertThat(((AnalysisSummaryException) e).code()).isEqualTo(CauseCode.RESULTS_INVALID));
    }

    @Test
    void textLongerThanTheContractAllowsIsRefused() {
        String json = "{\"tool_status\":\"error\",\"error\":\"pmd_failed\",\"error_detail\":\"" + "a".repeat(500)
                + "\",\"files_analysed\":2,\"pmd_exit_code\":1,\"pmd_version\":\"7.10.0\",\"max_methods\":20,"
                + "\"max_class_lines\":300}";

        assertThatThrownBy(() -> parse(json)).isInstanceOf(AnalysisSummaryException.class);
    }
}
