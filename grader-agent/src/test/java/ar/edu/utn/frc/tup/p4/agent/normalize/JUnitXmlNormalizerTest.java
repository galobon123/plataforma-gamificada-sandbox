package ar.edu.utn.frc.tup.p4.agent.normalize;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.result.NormalizedResult;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedSuite;
import ar.edu.utn.frc.tup.p4.agent.result.SuiteState;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A Spring suite is read from the JUnit XML of the console launcher, and only the selected suites are scored. */
class JUnitXmlNormalizerTest {

    private static final List<SuiteSpec> SUITES = List.of(
            new SuiteSpec("students", List.of("hidden.StudentPrefixHiddenTest"), List.of(), Duration.ofSeconds(60)));

    private static final String REPORT = """
            <?xml version="1.0" encoding="UTF-8"?>
            <testsuite name="JUnit Jupiter" tests="3" skipped="1" failures="1" errors="0">
              <testcase name="prefixFilters" classname="hidden.StudentPrefixHiddenTest" time="0.4"/>
              <testcase name="emptyPrefix" classname="hidden.StudentPrefixHiddenTest" time="0.1">
                <failure message="expected">a trace that must never travel</failure>
              </testcase>
              <testcase name="ordering" classname="hidden.StudentPrefixHiddenTest" time="0.0">
                <skipped/>
              </testcase>
              <testcase name="visible" classname="ar.edu.utn.student.StudentServiceVisibleTest" time="0.2"/>
            </testsuite>
            """;

    private final JUnitXmlNormalizer normalizer = new JUnitXmlNormalizer();

    @Test
    void readsTheStatusOfEverySelectedTestAndIgnoresTheRest() throws InvalidJUnitReportException {
        NormalizedResult result = normalizer.normalize(bytes(REPORT), SUITES);

        assertThat(result.suites()).singleElement()
                .extracting(NormalizedSuite::id, NormalizedSuite::status)
                .containsExactly("students", SuiteState.COMPLETED);
        assertThat(result.tests()).extracting(test -> test.test().methodName(), test -> test.status())
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("emptyPrefix", TestStatus.FAILED),
                        org.assertj.core.groups.Tuple.tuple("ordering", TestStatus.SKIPPED),
                        org.assertj.core.groups.Tuple.tuple("prefixFilters", TestStatus.PASSED));
    }

    @Test
    void anErrorChildIsWorseThanAFailure() throws InvalidJUnitReportException {
        String report = """
                <testsuites><testsuite name="s">
                  <testcase name="a" classname="hidden.StudentPrefixHiddenTest">
                    <failure message="assertion"/>
                    <error message="context"/>
                  </testcase>
                </testsuite></testsuites>
                """;

        NormalizedResult result = normalizer.normalize(bytes(report), SUITES);

        assertThat(result.tests()).singleElement().extracting(test -> test.status()).isEqualTo(TestStatus.ERROR);
    }

    @Test
    void dropsTheParenthesesJUnitWritesAroundAMethodName() throws InvalidJUnitReportException {
        String report = """
                <testsuite name="s"><testcase name="prefixFilters()" classname="hidden.StudentPrefixHiddenTest"/>
                  <testcase name="keeps [1]" classname="hidden.StudentPrefixHiddenTest"/></testsuite>
                """;

        NormalizedResult result = normalizer.normalize(bytes(report), SUITES);

        assertThat(result.tests()).extracting(test -> test.test().methodName())
                .containsExactly("keeps [1]", "prefixFilters");
    }

    @Test
    void refusesASuiteThatSelectsAClassTheReportDoesNotCarry() {
        assertThatThrownBy(() -> normalizer.normalize(bytes(REPORT),
                List.of(new SuiteSpec("api", List.of("hidden.Missing"), List.of(), Duration.ofSeconds(30)))))
                .isInstanceOf(InvalidJUnitReportException.class);
    }

    @Test
    void namesTheSuiteAndTheClassesTheReportDoesNotCarry() {
        assertThatThrownBy(() -> normalizer.normalize(bytes(REPORT),
                List.of(new SuiteSpec("api", List.of("hidden.Missing"), List.of(), Duration.ofSeconds(30)))))
                .isInstanceOf(InvalidJUnitReportException.class)
                .hasMessage("suite 'api' selects tests the run did not report: hidden.Missing");
    }

    @Test
    void namesOnlyTheSelectedClassesTheReportDoesNotCarry() {
        assertThatThrownBy(() -> normalizer.normalize(bytes(REPORT), List.of(new SuiteSpec("api",
                List.of("hidden.StudentPrefixHiddenTest", "hidden.Missing"), List.of(), Duration.ofSeconds(30)))))
                .isInstanceOf(UnreportedSuiteException.class)
                .hasMessage("suite 'api' selects tests the run did not report: hidden.Missing");
    }

    @Test
    void namesTheSelectedMethodsTheReportDoesNotCarry() {
        assertThatThrownBy(() -> normalizer.normalize(bytes(REPORT), List.of(new SuiteSpec("api",
                List.of("hidden.StudentPrefixHiddenTest"), List.of("prefixFilters", "absent"),
                Duration.ofSeconds(30)))))
                .isInstanceOf(UnreportedSuiteException.class)
                .hasMessage("suite 'api' selects tests the run did not report: hidden.StudentPrefixHiddenTest#absent");
    }

    @Test
    void aMalformedReportIsNotASuiteTheRunDidNotReport() {
        assertThatThrownBy(() -> normalizer.normalize(bytes("not xml"), SUITES))
                .isInstanceOf(InvalidJUnitReportException.class)
                .isNotInstanceOf(UnreportedSuiteException.class);
    }

    @Test
    void refusesAReportWithoutTestCases() {
        assertThatThrownBy(() -> normalizer.normalize(bytes("<testsuite name=\"empty\"/>"), SUITES))
                .isInstanceOf(InvalidJUnitReportException.class);
    }

    @Test
    void refusesSomethingThatIsNotAReport() {
        assertThatThrownBy(() -> normalizer.normalize(bytes("not xml at all"), SUITES))
                .isInstanceOf(InvalidJUnitReportException.class);
    }

    @Test
    void refusesAReportThatDeclaresADoctype() {
        String entity = """
                <?xml version="1.0"?>
                <!DOCTYPE testsuite [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
                <testsuite name="s"><testcase name="a" classname="hidden.StudentPrefixHiddenTest"/></testsuite>
                """;

        assertThatThrownBy(() -> normalizer.normalize(bytes(entity), SUITES))
                .isInstanceOf(InvalidJUnitReportException.class);
    }

    private static byte[] bytes(String report) {
        return report.getBytes(StandardCharsets.UTF_8);
    }
}
