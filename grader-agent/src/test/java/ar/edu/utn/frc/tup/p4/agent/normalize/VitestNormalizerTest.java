package ar.edu.utn.frc.tup.p4.agent.normalize;

import static ar.edu.utn.frc.tup.p4.agent.run.SupervisedFixtures.junit;
import static ar.edu.utn.frc.tup.p4.agent.run.SupervisedFixtures.testcase;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.manifest.VitestSuite;
import ar.edu.utn.frc.tup.p4.agent.result.CompilationState;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedResult;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedTest;
import ar.edu.utn.frc.tup.p4.agent.result.SuiteState;
import ar.edu.utn.frc.tup.p4.agent.result.TestRef;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The junit.xml of Vitest becomes the normalized result: class_name is the file, method_name the describe > it. */
class VitestNormalizerTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final String FILE = "generated.test.js";

    private final VitestNormalizer normalizer = new VitestNormalizer();

    private static VitestSuite suite(String id, List<String> files, List<String> names) {
        return new VitestSuite(id, files, names, TIMEOUT);
    }

    private NormalizedResult normalize(String xml, VitestSuite... suites) throws InvalidVitestReportException {
        return normalizer.normalize(xml.getBytes(StandardCharsets.UTF_8), List.of(suites)).orElseThrow();
    }

    @Test
    void aWholeFileSuiteTakesEveryTestOfTheFileWithItsStatus() throws InvalidVitestReportException {
        String xml = junit(
                testcase(FILE, "math > adds", ""),
                testcase(FILE, "math > breaks", "<failure message=\"x\">trace</failure>"),
                testcase(FILE, "math > throws", "<error message=\"x\">trace</error>"),
                testcase(FILE, "math > later", "<skipped/>"),
                testcase("other.test.js", "elsewhere", ""));

        NormalizedResult result = normalize(xml, suite("basics", List.of(FILE), List.of()));

        assertThat(result.compilation().status()).isEqualTo(CompilationState.OK);
        assertThat(result.suites()).singleElement().satisfies(suite -> {
            assertThat(suite.id()).isEqualTo("basics");
            assertThat(suite.status()).isEqualTo(SuiteState.COMPLETED);
            assertThat(suite.discovered()).extracting(TestRef::methodName)
                    .containsExactly("math > adds", "math > breaks", "math > later", "math > throws");
        });
        assertThat(result.tests()).extracting(NormalizedTest::status)
                .containsExactly(TestStatus.PASSED, TestStatus.FAILED, TestStatus.SKIPPED, TestStatus.ERROR);
        assertThat(result.tests()).extracting(test -> test.test().className()).containsOnly(FILE);
        assertThat(result.tests()).extracting(NormalizedTest::suite).containsOnly("basics");
    }

    @Test
    void aSuiteWithNamesKeepsOnlyThoseTests() throws InvalidVitestReportException {
        String xml = junit(testcase(FILE, "math > adds", ""), testcase(FILE, "math > breaks", "<failure/>"));

        NormalizedResult result = normalize(xml, suite("one", List.of(FILE), List.of("math > breaks")));

        assertThat(result.tests()).singleElement().satisfies(test -> {
            assertThat(test.test()).isEqualTo(new TestRef(FILE, "math > breaks"));
            assertThat(test.status()).isEqualTo(TestStatus.FAILED);
        });
    }

    @Test
    void aTestBelongsToEverySuiteThatPicksIt() throws InvalidVitestReportException {
        String xml = junit(testcase(FILE, "a", ""));

        NormalizedResult result = normalize(xml, suite("whole", List.of(FILE), List.of()),
                suite("named", List.of(FILE), List.of("a")));

        assertThat(result.tests()).extracting(NormalizedTest::suite).containsExactly("whole", "named");
    }

    @Test
    void aSuiteWhoseFilesLeftNoTestIsInError() throws InvalidVitestReportException {
        String xml = junit(testcase(FILE, "a", ""));

        NormalizedResult result = normalize(xml, suite("ok", List.of(FILE), List.of()),
                suite("missing", List.of("gone.test.js"), List.of()));

        assertThat(result.suites()).extracting(suite -> suite.status())
                .containsExactly(SuiteState.COMPLETED, SuiteState.ERROR);
    }

    @Test
    void aRepeatedNameKeepsTheWorstStatusButASkipDoesNotHideAPass() throws InvalidVitestReportException {
        String xml = junit(testcase(FILE, "dup", ""), testcase(FILE, "dup", "<failure/>"),
                testcase(FILE, "skipped then passed", "<skipped/>"), testcase(FILE, "skipped then passed", ""));

        NormalizedResult result = normalize(xml, suite("s", List.of(FILE), List.of()));

        assertThat(result.tests()).extracting(test -> test.test().methodName() + "=" + test.status())
                .containsExactly("dup=FAILED", "skipped then passed=PASSED");
    }

    @Test
    void aLeadingDotSlashOfTheClassnameIsIgnored() throws InvalidVitestReportException {
        String xml = junit(testcase("./" + FILE, "a", ""));

        assertThat(normalize(xml, suite("s", List.of(FILE), List.of())).tests()).hasSize(1);
    }

    @Test
    void aReportWithoutTestcasesProvesNothingRan() throws InvalidVitestReportException {
        byte[] empty = junit().getBytes(StandardCharsets.UTF_8);

        assertThat(normalizer.normalize(empty, List.of(suite("s", List.of(FILE), List.of())))).isEmpty();
    }

    @Test
    void aReportThatIsNotXmlIsRefused() {
        assertThatThrownBy(() -> normalizer.normalize("not xml".getBytes(StandardCharsets.UTF_8),
                List.of(suite("s", List.of(FILE), List.of()))))
                .isInstanceOf(InvalidVitestReportException.class);
    }

    @Test
    void aReportWithADoctypeIsRefusedSoNoEntityIsExpanded() {
        String bomb = "<?xml version=\"1.0\"?><!DOCTYPE lolz [<!ENTITY lol \"lol\">]><testsuites>&lol;</testsuites>";

        assertThatThrownBy(() -> normalizer.normalize(bomb.getBytes(StandardCharsets.UTF_8),
                List.of(suite("s", List.of(FILE), List.of()))))
                .isInstanceOf(InvalidVitestReportException.class);
    }

    @Test
    void aRunThatEndedBeforeTheTestsGivesEverySuiteTheSameStateAndNoTest() {
        NormalizedResult result = normalizer.unfinished(
                List.of(suite("a", List.of(FILE), List.of()), suite("b", List.of(FILE), List.of())), SuiteState.TIMEOUT);

        assertThat(result.compilation().status()).isEqualTo(CompilationState.OK);
        assertThat(result.suites()).extracting(suite -> suite.id() + "=" + suite.status())
                .containsExactly("a=TIMEOUT", "b=TIMEOUT");
        assertThat(result.tests()).isEmpty();
    }

    @Test
    void filesThatDoNotParseAreAGradeNotAnInfrastructureFailure() {
        NormalizedResult result = normalizer.notRunnable("syntax error");

        assertThat(result.compilation().status()).isEqualTo(CompilationState.FAILED);
        assertThat(result.compilation().reason()).isEqualTo("syntax error");
        assertThat(result.suites()).isEmpty();
        assertThat(result.tests()).isEmpty();
    }
}
