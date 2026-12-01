package ar.edu.utn.frc.tup.p4.agent.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.agent.manifest.VitestSuite;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedResult;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedTest;
import ar.edu.utn.frc.tup.p4.agent.result.SuiteState;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The contract rests on what Vitest really writes: {@code classname} is the test file relative to the root of the bundle
 * and {@code name} is the {@code describe > it} path. {@code junit-mixed.xml} is the {@code junit.xml} that vitest 3.2.7
 * wrote inside the real {@code node22-vitest} image, run through the real supervisor with the production flags, for a
 * bundle with a nested describe, a failure, a skip, a top-level test and a second test file in a folder
 * (see {@code src/test/resources/vitest/README.md}).
 */
class VitestNormalizerRealReportTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final String ROOT_FILE = "generated.test.js";
    private static final String NESTED_FILE = "tests/other.spec.js";

    private final VitestNormalizer normalizer = new VitestNormalizer();

    private static byte[] realReport() throws IOException {
        try (InputStream in = VitestNormalizerRealReportTest.class.getResourceAsStream("/vitest/junit-mixed.xml")) {
            return in.readAllBytes();
        }
    }

    private NormalizedResult normalize(VitestSuite... suites) throws Exception {
        return normalizer.normalize(realReport(), List.of(suites)).orElseThrow();
    }

    @Test
    void aSuiteOfTheWholeFileTakesEveryTestWithItsDescribePath() throws Exception {
        NormalizedResult result = normalize(new VitestSuite("root", List.of(ROOT_FILE), List.of(), TIMEOUT));

        assertThat(result.tests()).extracting(test -> test.test().methodName() + "=" + test.status())
                .containsExactly(
                        "math > adds=PASSED",
                        "math > breaks on purpose=FAILED",
                        "math > nested > divides=PASSED",
                        "math > nested > is skipped=SKIPPED",
                        "math > throws=PASSED",
                        "top level test=PASSED");
        assertThat(result.tests()).extracting(test -> test.test().className()).containsOnly(ROOT_FILE);
    }

    @Test
    void aTestFileInAFolderIsNamedByItsPathRelativeToTheRootOfTheBundle() throws Exception {
        NormalizedResult result = normalize(new VitestSuite("nested", List.of(NESTED_FILE), List.of(), TIMEOUT));

        assertThat(result.tests()).singleElement().satisfies(test -> {
            assertThat(test.test().className()).isEqualTo("tests/other.spec.js");
            assertThat(test.test().methodName()).isEqualTo("other file > works");
            assertThat(test.status()).isEqualTo(TestStatus.PASSED);
        });
    }

    @Test
    void aSuiteWithNamesKeepsThoseAndTheEscapedGreaterThanIsReadBack() throws Exception {
        NormalizedResult result = normalize(new VitestSuite("some", List.of(ROOT_FILE),
                List.of("math > nested > divides", "top level test"), TIMEOUT));

        assertThat(result.tests()).extracting(NormalizedTest::status).containsExactly(TestStatus.PASSED,
                TestStatus.PASSED);
        assertThat(result.suites()).singleElement().satisfies(suite ->
                assertThat(suite.status()).isEqualTo(SuiteState.COMPLETED));
    }

    @Test
    void aFileThatIsNotInTheReportLeavesTheSuiteInError() throws Exception {
        NormalizedResult result = normalize(new VitestSuite("gone", List.of("tests/missing.test.js"), List.of(),
                TIMEOUT));

        assertThat(result.suites()).singleElement().satisfies(suite ->
                assertThat(suite.status()).isEqualTo(SuiteState.ERROR));
    }

    @Test
    void theTextOfTheFailureNeverReachesTheResult() throws Exception {
        NormalizedResult result = normalize(new VitestSuite("root", List.of(ROOT_FILE), List.of(), TIMEOUT));

        assertThat(result.toString()).doesNotContain("AssertionError").doesNotContain("Object.is equality");
    }
}
