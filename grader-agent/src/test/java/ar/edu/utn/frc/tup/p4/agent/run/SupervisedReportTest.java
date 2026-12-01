package ar.edu.utn.frc.tup.p4.agent.run;

import static ar.edu.utn.frc.tup.p4.agent.run.SupervisedFixtures.envelope;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** The envelope of the layer 1 supervisor is read between the lines framed by the nonce. */
class SupervisedReportTest {

    private static final String NONCE = "0123456789abcdef0123456789abcdef";
    private static final String REPORTS = "\"reportsTarGzB64\":\"[^\"]*\"";

    @Test
    void readsTheResultTheExitCodeTheReportAndTheOutputOfTheStudent() throws RunException {
        String stdout = "noise\n" + envelope(NONCE, "FINISHED", 1, "<testsuites/>", "hello\n", "oops\n");

        SupervisedReport report = SupervisedReport.parse(stdout, NONCE);

        assertThat(report.result()).isEqualTo("FINISHED");
        assertThat(report.toolExitCode()).isEqualTo(1);
        assertThat(new String(report.junitXml().orElseThrow(), StandardCharsets.UTF_8)).isEqualTo("<testsuites/>");
        assertThat(report.evidence().stdout()).isEqualTo("hello\n");
        assertThat(report.evidence().stderr()).isEqualTo("oops\n");
        assertThat(report.evidence().truncated()).isFalse();
    }

    @Test
    void aRunWithoutReportsHasNoJunitXml() throws RunException {
        SupervisedReport report = SupervisedReport.parse(envelope(NONCE, "FINISHED", 0, null, "", ""), NONCE);

        assertThat(report.junitXml()).isEmpty();
    }

    @Test
    void aMissingToolExitCodeIsNull() throws RunException {
        SupervisedReport report = SupervisedReport.parse(envelope(NONCE, "KILLED", null, null, "", ""), NONCE);

        assertThat(report.toolExitCode()).isNull();
    }

    @Test
    void anEnvelopeFramedByAnotherNonceIsNotTheOneOfThisRun() {
        String forged = envelope("ffffffffffffffffffffffffffffffff", "FINISHED", 0, null, "", "");

        assertThatThrownBy(() -> SupervisedReport.parse(forged, NONCE))
                .isInstanceOf(RunException.class).hasMessageContaining("missing");
    }

    @Test
    void anEnvelopeThatIsNotJsonIsRefused() {
        String stdout = "---SANDBOX-" + NONCE + "-INICIO---\nnot json\n---SANDBOX-" + NONCE + "-FIN---\n";

        assertThatThrownBy(() -> SupervisedReport.parse(stdout, NONCE))
                .isInstanceOf(RunException.class).hasMessageContaining("JSON");
    }

    @Test
    void anUnknownSchemaIsRefused() {
        String stdout = "---SANDBOX-" + NONCE + "-INICIO---\n{\"schema\":\"other\"}\n---SANDBOX-" + NONCE
                + "-FIN---\n";

        assertThatThrownBy(() -> SupervisedReport.parse(stdout, NONCE))
                .isInstanceOf(RunException.class).hasMessageContaining("schema");
    }

    @Test
    void anOutputThatIsNotBase64IsRefused() {
        String broken = envelope(NONCE, "FINISHED", 0, null, "", "")
                .replace("\"stdoutB64\":\"\"", "\"stdoutB64\":\"%%\"");

        assertThatThrownBy(() -> SupervisedReport.parse(broken, NONCE))
                .isInstanceOf(RunException.class).hasMessageContaining("base64");
    }

    @Test
    void reportsThatAreNotATarGzAreRefused() {
        String broken = envelope(NONCE, "FINISHED", 0, "<a/>", "", "")
                .replaceAll(REPORTS, "\"reportsTarGzB64\":\"AAAA\"");

        assertThatThrownBy(() -> SupervisedReport.parse(broken, NONCE))
                .isInstanceOf(RunException.class).hasMessageContaining("reports");
    }

    @Test
    void aReportsFolderWithoutJunitXmlHasNoJunitXml() throws RunException {
        String other = envelope(NONCE, "FINISHED", 0, "<a/>", "", "").replaceAll(REPORTS,
                "\"reportsTarGzB64\":\"" + SupervisedFixtures.reportsTarGzB64("other.xml", "<a/>") + "\"");

        assertThat(SupervisedReport.parse(other, NONCE).junitXml()).isEmpty();
    }
}
