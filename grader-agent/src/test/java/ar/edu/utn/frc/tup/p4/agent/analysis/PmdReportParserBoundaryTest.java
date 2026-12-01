package ar.edu.utn.frc.tup.p4.agent.analysis;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("PmdReportParser hostile input and boundary tests")
class PmdReportParserBoundaryTest {

    @Nested
    @DisplayName("Structural and attribute validation")
    class StructuralValidation {

        @ParameterizedTest
        @ValueSource(strings = {"<pmd></pmd>", "<pmd version=\"   \"></pmd>"})
        void missingOrBlankPmdVersionThrowsInvalid(String xml) {
            assertThatThrownBy(() -> PmdReportParser.parse(xml.getBytes(StandardCharsets.UTF_8)))
                    .isInstanceOf(PmdReportException.class)
                    .hasMessageContaining("<pmd> has no version");
        }


        @ParameterizedTest
        @ValueSource(strings = {"<file></file>", "<file name=\" \"></file>"})
        void missingOrBlankFileNameThrowsInvalid(String file) {
            String xml = "<pmd version=\"7.0\">" + file + "</pmd>";
            assertThatThrownBy(() -> PmdReportParser.parse(xml.getBytes(StandardCharsets.UTF_8)))
                    .isInstanceOf(PmdReportException.class)
                    .hasMessageContaining("<file> has no name");
        }


        @Test
        void violationMissingRuleThrowsInvalid() {
            String xml = "<pmd version=\"7.0\"><file name=\"A.java\"><violation beginline=\"1\" endline=\"2\"></violation></file></pmd>";
            assertThatThrownBy(() -> PmdReportParser.parse(xml.getBytes(StandardCharsets.UTF_8)))
                    .isInstanceOf(PmdReportException.class)
                    .hasMessageContaining("<violation> has no rule");
        }

        @Test
        void violationMissingBeginlineThrowsInvalid() {
            String xml = "<pmd version=\"7.0\"><file name=\"A.java\"><violation rule=\"R\" endline=\"2\"></violation></file></pmd>";
            assertThatThrownBy(() -> PmdReportParser.parse(xml.getBytes(StandardCharsets.UTF_8)))
                    .isInstanceOf(PmdReportException.class)
                    .hasMessageContaining("<violation> has no beginline");
        }

        @ParameterizedTest
        @ValueSource(strings = {"not-a-number", "-1", "1.5"})
        void violationNonPositiveOrNonIntegerLinesThrowsInvalid(String invalidLine) {
            String xml = "<pmd version=\"7.0\"><file name=\"A.java\"><violation rule=\"R\" beginline=\""
                    + invalidLine + "\" endline=\"10\"></violation></file></pmd>";
            assertThatThrownBy(() -> PmdReportParser.parse(xml.getBytes(StandardCharsets.UTF_8)))
                    .isInstanceOf(PmdReportException.class);
        }

        @Test
        void unexpectedChildElementThrowsInvalid() {
            String xml = "<pmd version=\"7.0\"><somethingUnexpected/></pmd>";
            assertThatThrownBy(() -> PmdReportParser.parse(xml.getBytes(StandardCharsets.UTF_8)))
                    .isInstanceOf(PmdReportException.class)
                    .hasMessageContaining("unexpected element <somethingUnexpected>");
        }

        @Test
        void unexpectedGrandchildElementThrowsInvalid() {
            String xml = "<pmd version=\"7.0\"><file name=\"A.java\"><unknownInner/></file></pmd>";
            assertThatThrownBy(() -> PmdReportParser.parse(xml.getBytes(StandardCharsets.UTF_8)))
                    .isInstanceOf(PmdReportException.class)
                    .hasMessageContaining("unexpected element <unknownInner>");
        }
    }

    @Nested
    @DisplayName("Error tracking and message truncation")
    class ErrorTrackingAndTruncation {

        @Test
        void countsErrorAndConfigErrorElements() throws PmdReportException {
            String xml = "<pmd version=\"7.0\">"
                    + "<error filename=\"Broken1.java\" msg=\"Syntax error\"/>"
                    + "<configerror rule=\"BrokenRule\" msg=\"Bad rule config\"/>"
                    + "<error filename=\"Broken2.java\" msg=\"Compile error\"/>"
                    + "</pmd>";

            PmdReport report = PmdReportParser.parse(xml.getBytes(StandardCharsets.UTF_8));
            assertThat(report.version()).isEqualTo("7.0");
            assertThat(report.findings()).isEmpty();
            assertThat(report.toolErrors()).isEqualTo(3);
        }

        @Test
        void suppressedViolationMissingFilenameThrowsInvalid() {
            String xml = "<pmd version=\"7.0\"><suppressedviolation msg=\"no file\"/></pmd>";
            assertThatThrownBy(() -> PmdReportParser.parse(xml.getBytes(StandardCharsets.UTF_8)))
                    .isInstanceOf(PmdReportException.class)
                    .hasMessageContaining("<suppressedviolation> has no filename");
        }
    }
}
