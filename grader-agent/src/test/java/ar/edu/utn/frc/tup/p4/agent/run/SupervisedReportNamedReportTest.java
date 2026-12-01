package ar.edu.utn.frc.tup.p4.agent.run;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/** The named-report overload reads one exact file and the original overload keeps reading junit.xml. */
class SupervisedReportNamedReportTest {
    private static final String NONCE = "0123456789abcdef0123456789abcdef";
    private static final String EMPTY_REPORTS = "\"reportsTarGzB64\":\"\"";

    @Test
    void theOriginalOverloadIgnoresATrxReport() throws RunException {
        assertThat(SupervisedReport.parse(withReport("results.trx", "<TestRun/>"), NONCE).junitXml()).isEmpty();
    }

    @Test
    void theOriginalOverloadIsTheJunitXmlOverload() throws RunException {
        String stdout = withReport("junit.xml", "<testsuites/>");

        assertThat(SupervisedReport.parse(stdout, NONCE).junitXml()).hasValueSatisfying(bytes ->
                assertThat(new String(bytes, StandardCharsets.UTF_8)).isEqualTo("<testsuites/>"));
        assertThat(SupervisedReport.parse(stdout, NONCE, "junit.xml").junitXml()).hasValueSatisfying(bytes ->
                assertThat(bytes).isEqualTo("<testsuites/>".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void theNamedOverloadReadsTheTrxReport() throws RunException {
        assertThat(SupervisedReport.parse(withReport("results.trx", "<TestRun/>"), NONCE, "results.trx").junitXml())
                .hasValueSatisfying(bytes -> assertThat(new String(bytes, StandardCharsets.UTF_8))
                        .isEqualTo("<TestRun/>"));
    }

    @Test
    void theNamedOverloadIgnoresJunitXml() throws RunException {
        assertThat(SupervisedReport.parse(withReport("junit.xml", "<testsuites/>"), NONCE, "results.trx").junitXml())
                .isEmpty();
    }

    @Test
    void theNameIsMatchedExactly() throws RunException {
        for (String other : new String[] {"Results.trx", "results.trx.bak", "nested/results.trx"}) {
            assertThat(SupervisedReport.parse(withReport(other, "<TestRun/>"), NONCE, "results.trx").junitXml())
                    .as(other).isEmpty();
        }
    }

    @Test
    void theEnvelopeFieldsDoNotDependOnTheReportName() throws RunException {
        String stdout = SupervisedFixtures.envelope(NONCE, "WALL_LIMIT", 7, null, "out", "err");

        SupervisedReport junit = SupervisedReport.parse(stdout, NONCE);
        SupervisedReport trx = SupervisedReport.parse(stdout, NONCE, "results.trx");

        assertThat(trx.result()).isEqualTo(junit.result()).isEqualTo("WALL_LIMIT");
        assertThat(trx.toolExitCode()).isEqualTo(junit.toolExitCode()).isEqualTo(7);
        assertThat(trx.evidence()).isEqualTo(junit.evidence());
    }

    private static String withReport(String name, String content) {
        return SupervisedFixtures.envelope(NONCE, "FINISHED", 0, null, "", "").replace(EMPTY_REPORTS,
                "\"reportsTarGzB64\":\"" + SupervisedFixtures.reportsTarGzB64(name, content) + "\"");
    }
}
