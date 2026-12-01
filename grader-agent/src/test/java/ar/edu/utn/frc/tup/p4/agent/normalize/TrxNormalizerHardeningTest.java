package ar.edu.utn.frc.tup.p4.agent.normalize;

import ar.edu.utn.frc.tup.p4.agent.result.NormalizedResult;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedTest;
import ar.edu.utn.frc.tup.p4.agent.result.SuiteState;
import ar.edu.utn.frc.tup.p4.agent.result.TestRef;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Edge cases of hostile or unusual TRX that the MSTest normalizer must keep handling the same way. */
class TrxNormalizerHardeningTest {
    private static final String CLASS = "Exercise.Hidden.AdditionTests";
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final List<SuiteSpec> WHOLE_CLASS = List.of(new SuiteSpec("all", List.of(CLASS), List.of(),
            TIMEOUT));

    @ParameterizedTest
    @CsvSource({
        "Passed,Error,ERROR", "Error,Passed,ERROR", "Failed,Error,ERROR", "Passed,Failed,FAILED",
        "Failed,NotExecuted,FAILED", "NotExecuted,Passed,SKIPPED", "Passed,NotExecuted,SKIPPED",
        "Passed,Passed,PASSED"})
    void rowsOfTheSameMethodKeepTheWorstStatus(String first, String second, TestStatus expected) throws Exception {
        String trx = report(definition("one", CLASS, "Adds") + definition("two", CLASS, "Adds"),
                result("one", first) + result("two", second), 2);

        assertThat(normalize(trx, WHOLE_CLASS).tests()).singleElement()
                .extracting(NormalizedTest::status).isEqualTo(expected);
    }

    @Test
    void repeatedDefinitionIdsAreRejected() {
        String trx = report(definition("one", CLASS, "Adds") + definition("one", CLASS, "Other"),
                result("one", "Passed"), 1);

        assertInvalid(trx);
    }

    @Test
    void blankClassOrMethodNamesAreRejected() {
        assertInvalid(report(definition("one", " ", "Adds"), result("one", "Passed"), 1));
        assertInvalid(report(definition("one", CLASS, ""), result("one", "Passed"), 1));
    }

    @Test
    void resultsOfClassesOutsideTheSuitesAreLeftOut() throws Exception {
        String trx = report(definition("one", CLASS, "Adds") + definition("two", "Exercise.Hidden.Unlisted", "Adds"),
                result("one", "Passed") + result("two", "Failed"), 2);

        NormalizedResult normalized = normalize(trx, WHOLE_CLASS);

        assertThat(normalized.tests()).extracting(test -> test.test().className()).containsExactly(CLASS);
        assertThat(normalized.suites()).singleElement().satisfies(suite -> {
            assertThat(suite.status()).isEqualTo(SuiteState.COMPLETED);
            assertThat(suite.discovered()).containsExactly(new TestRef(CLASS, "Adds"));
        });
    }

    @Test
    void aSuiteWhoseClassHasNoResultsIsRejected() {
        String trx = report(definition("one", CLASS, "Adds"), result("one", "Passed"), 1);
        List<SuiteSpec> unknown = List.of(new SuiteSpec("ghost", List.of("Exercise.Hidden.Missing"), List.of(),
                TIMEOUT));

        assertInvalid(trx, unknown);
    }

    @Test
    void testsAreSortedByClassAndMethodAndSuitesKeepTheManifestOrder() throws Exception {
        String other = "Exercise.Hidden.BTests";
        String first = "Exercise.Hidden.ATests";
        String trx = report(definition("1", other, "Zeta") + definition("2", first, "Beta")
                        + definition("3", first, "Alpha") + definition("4", other, "Alpha"),
                result("1", "Passed") + result("2", "Passed") + result("3", "Failed") + result("4", "Passed"), 4);
        List<SuiteSpec> suites = List.of(new SuiteSpec("second", List.of(other), List.of(), TIMEOUT),
                new SuiteSpec("first", List.of(first), List.of(), TIMEOUT));

        NormalizedResult normalized = normalize(trx, suites);

        assertThat(normalized.suites()).extracting(suite -> suite.id()).containsExactly("second", "first");
        assertThat(normalized.tests()).extracting(test -> test.suite() + ":" + test.test().className() + "."
                + test.test().methodName()).containsExactly("second:" + other + ".Alpha", "second:" + other + ".Zeta",
                "first:" + first + ".Alpha", "first:" + first + ".Beta");
    }

    @Test
    void aTestSelectedByTwoSuitesCountsInBoth() throws Exception {
        String trx = report(definition("one", CLASS, "Adds"), result("one", "Passed"), 1);
        List<SuiteSpec> suites = List.of(new SuiteSpec("a", List.of(CLASS), List.of(), TIMEOUT),
                new SuiteSpec("b", List.of(CLASS), List.of("Adds"), TIMEOUT));

        assertThat(normalize(trx, suites).tests()).extracting(NormalizedTest::suite).containsExactly("a", "b");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "abc", "1.5", "-1", "99999999999999999999", "2147483647"})
    void aTotalThatIsNotTheRowCountIsRejected(String total) {
        String trx = report(definition("one", CLASS, "Adds"), result("one", "Passed"), 1)
                .replace("total=\"1\"", "total=\"" + total + "\"");

        assertInvalid(trx);
    }

    @Test
    void missingOrRepeatedCountersAreRejected() {
        String trx = report(definition("one", CLASS, "Adds"), result("one", "Passed"), 1);
        String counters = "<Counters total=\"1\" />";

        assertInvalid(trx.replace(counters, ""));
        assertInvalid(trx.replace(counters, counters + counters));
    }

    @Test
    void anotherRootElementIsRejected() {
        String trx = report(definition("one", CLASS, "Adds"), result("one", "Passed"), 1)
                .replace("<TestRun ", "<TestRuns ").replace("</TestRun>", "</TestRuns>");

        assertInvalid(trx);
    }

    @Test
    void anInternalEntityDeclarationIsRejected() {
        String trx = "<!DOCTYPE TestRun [<!ENTITY lol \"lol\"><!ENTITY lol2 \"&lol;&lol;&lol;\">]>"
                + report(definition("one", CLASS, "Adds"), result("one", "Passed"), 1);

        assertInvalid(trx);
    }

    @Test
    void theFailureMessageNeverQuotesTheReport() {
        // A malformed attribute value (secret, no closing quote) breaks XML well-formedness, so the
        // XML parser itself throws with the secret quoted in its native message. normalize() must
        // still discard it: production only keeps the exception's class name, never its message.
        String secret = "do-not-leak-" + "x".repeat(8);
        String trx = report(definition("one", CLASS, "Adds"),
                "<UnitTestResult testId=\"one\" outcome=\"" + secret, 1);

        assertThatThrownBy(() -> normalize(trx, WHOLE_CLASS)).isInstanceOf(InvalidTrxReportException.class)
                .hasMessageNotContaining(secret).hasNoCause();
    }

    private static NormalizedResult normalize(String trx, List<SuiteSpec> suites) throws InvalidTrxReportException {
        return new TrxNormalizer().normalize(trx.getBytes(StandardCharsets.UTF_8), suites);
    }

    private static void assertInvalid(String trx) {
        assertInvalid(trx, WHOLE_CLASS);
    }

    private static void assertInvalid(String trx, List<SuiteSpec> suites) {
        assertThatThrownBy(() -> normalize(trx, suites)).isInstanceOf(InvalidTrxReportException.class);
    }

    private static String definition(String id, String className, String method) {
        return "<UnitTest id=\"%s\"><TestMethod className=\"%s\" name=\"%s\" /></UnitTest>"
                .formatted(id, className, method);
    }

    private static String result(String id, String outcome) {
        return "<UnitTestResult testId=\"%s\" outcome=\"%s\" />".formatted(id, outcome);
    }

    private static String report(String definitions, String results, int total) {
        return """
                <TestRun xmlns="http://microsoft.com/schemas/VisualStudio/TeamTest/2010">
                  <TestDefinitions>%s</TestDefinitions>
                  <Results>%s</Results>
                  <ResultSummary><Counters total="%d" /></ResultSummary>
                </TestRun>
                """.formatted(definitions, results, total);
    }
}
