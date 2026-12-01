package ar.edu.utn.frc.tup.p4.agent.normalize;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.result.NormalizedResult;
import ar.edu.utn.frc.tup.p4.agent.result.TestRef;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SuiteSelectionTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private static Map<TestRef, TestStatus> report() {
        Map<TestRef, TestStatus> results = new LinkedHashMap<>();
        results.put(new TestRef("pkg.AddTest", "adds"), TestStatus.PASSED);
        results.put(new TestRef("pkg.AddTest", "overflows"), TestStatus.FAILED);
        results.put(new TestRef("pkg.SubTest", "subtracts"), TestStatus.ERROR);
        return results;
    }

    private static SuiteSpec suite(String id, List<String> classes, List<String> methods) {
        return new SuiteSpec(id, classes, methods, TIMEOUT);
    }

    @Test
    void aWholeClassSuiteSelectsEveryTestOfThatClassOnly() {
        NormalizedResult result = SuiteSelection.select(report(), List.of(suite("add", List.of("pkg.AddTest"), List.of())));

        assertThat(result.tests()).hasSize(2);
        assertThat(result.tests()).extracting(t -> t.test().methodName()).containsExactlyInAnyOrder("adds", "overflows");
        assertThat(result.tests()).extracting(t -> t.suite()).containsOnly("add");
    }

    @Test
    void methodsNarrowTheSuiteToTheListedTests() {
        NormalizedResult result = SuiteSelection.select(report(),
                List.of(suite("one", List.of("pkg.AddTest"), List.of("overflows"))));

        assertThat(result.tests()).singleElement().satisfies(t -> {
            assertThat(t.test().methodName()).isEqualTo("overflows");
            assertThat(t.status()).isEqualTo(TestStatus.FAILED);
        });
    }

    @Test
    void suitesKeepTheOrderOfTheManifestAndCarryTheirOwnTests() {
        NormalizedResult result = SuiteSelection.select(report(), List.of(
                suite("second", List.of("pkg.SubTest"), List.of()),
                suite("first", List.of("pkg.AddTest"), List.of())));

        assertThat(result.suites()).extracting(s -> s.id()).containsExactly("second", "first");
        assertThat(result.tests().get(0).suite()).isEqualTo("second");
    }

    @Test
    void aSuiteMaySelectSeveralClasses() {
        NormalizedResult result = SuiteSelection.select(report(),
                List.of(suite("all", List.of("pkg.AddTest", "pkg.SubTest"), List.of())));

        assertThat(result.tests()).hasSize(3);
    }

    @Test
    void aClassTheRunDidNotReportIsNamedInTheFailure() {
        assertThatThrownBy(() -> SuiteSelection.select(report(), List.of(suite("ghost", List.of("pkg.GhostTest"), List.of()))))
                .isInstanceOf(SuiteSelectionException.class)
                .hasMessageContaining("suite 'ghost'")
                .hasMessageContaining("pkg.GhostTest");
    }

    @Test
    void aMissingMethodIsNamedAsClassHashMethod() {
        assertThatThrownBy(() -> SuiteSelection.select(report(),
                List.of(suite("m", List.of("pkg.AddTest"), List.of("adds", "missing")))))
                .isInstanceOf(SuiteSelectionException.class)
                .hasMessageContaining("pkg.AddTest#missing");
    }

    @Test
    void oneUnreportedClassFailsTheWholeSelectionEvenWhenAnotherClassMatched() {
        assertThatThrownBy(() -> SuiteSelection.select(report(),
                List.of(suite("mix", List.of("pkg.AddTest", "pkg.GhostTest"), List.of()))))
                .isInstanceOf(SuiteSelectionException.class)
                .hasMessageContaining("pkg.GhostTest")
                .hasMessageNotContaining("pkg.AddTest,");
    }
}
