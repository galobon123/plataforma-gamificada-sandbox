package ar.edu.utn.frc.tup.p4.agent.normalize;

import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TrxNormalizerTest {
    private static final List<SuiteSpec> SUITES = List.of(new SuiteSpec("addition",
            List.of("Exercise.Hidden.AdditionTests"), List.of("Adds"), Duration.ofSeconds(30)));

    @ParameterizedTest
    @CsvSource({"Passed,PASSED", "Failed,FAILED", "NotExecuted,SKIPPED", "Error,ERROR", "Inconclusive,SKIPPED",
            "Pending,ERROR", "Warning,ERROR", "Disconnected,ERROR", "NotRunnable,ERROR", "InProgress,ERROR",
            "PassedButRunAborted,ERROR", "Timeout,ERROR", "Aborted,ERROR"})
    void normalizesMstestOutcomesIncludingAllSkipped(String outcome, TestStatus expected) throws Exception {
        var result = new TrxNormalizer().normalize(trx(outcome).getBytes(StandardCharsets.UTF_8), SUITES);
        assertThat(result.tests()).hasSize(1);
        assertThat(result.tests().getFirst().status()).isEqualTo(expected);
        assertThat(result.tests().getFirst().test().className()).isEqualTo("Exercise.Hidden.AdditionTests");
    }

    @Test
    void refusesZeroTestsMalformedXmlUnknownIdsMissingSelectionsAndEntities() {
        for (String invalid : List.of("<TestRun/>", "<bad", trx("Unknown"),
                trx("Passed").replace("total=\"1\"", "total=\"2\""),
                trx("Passed").replace("testId=\"one\"", "testId=\"missing\""),
                trx("Passed").replace("name=\"Adds\"", "name=\"Other\""),
                "<!DOCTYPE TestRun [<!ENTITY x SYSTEM 'file:///etc/passwd'>]>" + trx("Passed"))) {
            assertThatThrownBy(() -> new TrxNormalizer().normalize(invalid.getBytes(StandardCharsets.UTF_8), SUITES))
                    .isInstanceOf(InvalidTrxReportException.class);
        }
    }

    private static String trx(String outcome) {
        return """
                <TestRun xmlns="http://microsoft.com/schemas/VisualStudio/TeamTest/2010">
                  <TestDefinitions><UnitTest id="one"><TestMethod className="Exercise.Hidden.AdditionTests"
                    name="Adds" /></UnitTest></TestDefinitions>
                  <Results><UnitTestResult testId="one" outcome="%s" /></Results>
                  <ResultSummary><Counters total="1" /></ResultSummary>
                </TestRun>
                """.formatted(outcome);
    }
}
