package ar.edu.utn.frc.tup.p4.grading.domain.scoring;

import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSelect;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.config.ScoringMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ScoreCalculatorTest {

    private static final String BASIC_TEST_CLASS = "ej4.BasicTest";
    private static final String EDGE_TEST_CLASS = "ej4.EdgeTest";

    @Test
    @DisplayName("score() throws NullPointerException when arguments are null")
    void nullArgumentsThrowNullPointerException() {
        final GradingConfig config = config(List.of(suite("s1", 100, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS))));
        final NormalizedResult result = new NormalizedResult(Compilation.ok(), List.of(), List.of());

        assertThatThrownBy(() -> ScoreCalculator.score(null, result))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("config must not be null");

        assertThatThrownBy(() -> ScoreCalculator.score(config, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("result must not be null");
    }

    @Test
    @DisplayName("Compilation failure yields 0 earned points across all suites")
    void compilationFailureYieldsZeroEarnedPointsAcrossAllSuites() {
        final GradingSuite suite1 = suite("basics", 40, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS));
        final GradingSuite suite2 = suite("edges", 60, ScoringMode.ALL_OR_NOTHING, List.of(EDGE_TEST_CLASS));
        final GradingConfig config = config(List.of(suite1, suite2));

        final NormalizedResult result = new NormalizedResult(
                Compilation.failed(),
                List.of(
                        normalizedSuite("basics", SuiteState.COMPLETED, List.of(new TestRef(BASIC_TEST_CLASS, "test1"))),
                        normalizedSuite("edges", SuiteState.COMPLETED, List.of(new TestRef(EDGE_TEST_CLASS, "testEdge")))
                ),
                List.of(
                        test("basics", BASIC_TEST_CLASS, "test1", TestStatus.PASSED),
                        test("edges", EDGE_TEST_CLASS, "testEdge", TestStatus.PASSED)
                )
        );

        final ScoreResult score = ScoreCalculator.score(config, result);

        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(score.max()).isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(score.suites()).hasSize(2);

        final SuiteScore score1 = score.suites().get(0);
        assertThat(score1.suiteId()).isEqualTo("basics");
        assertThat(score1.earned()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(score1.max()).isEqualByComparingTo(new BigDecimal("40.00"));

        final SuiteScore score2 = score.suites().get(1);
        assertThat(score2.suiteId()).isEqualTo("edges");
        assertThat(score2.earned()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(score2.max()).isEqualByComparingTo(new BigDecimal("60.00"));
    }

    @Test
    @DisplayName("Proportional suite with 8 of 10 passed tests on a single suite awards 80.00 of 100.00 points")
    void proportionalSuitePartialPass() {
        final GradingSuite basicSuite = suite("basicos", 40, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS));
        final GradingConfig config = config(List.of(basicSuite));

        final List<TestRef> discovered = new ArrayList<>();
        final List<NormalizedTest> tests = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            final String methodName = "method" + i;
            discovered.add(new TestRef(BASIC_TEST_CLASS, methodName));
            final TestStatus status = (i < 8) ? TestStatus.PASSED : TestStatus.FAILED;
            tests.add(test("basicos", BASIC_TEST_CLASS, methodName, status));
        }

        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(normalizedSuite("basicos", SuiteState.COMPLETED, discovered)),
                tests
        );

        final ScoreResult score = ScoreCalculator.score(config, result);

        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("80.00"));
        assertThat(score.max()).isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(score.suites()).hasSize(1);
        final SuiteScore suiteScore = score.suites().get(0);
        assertThat(suiteScore.suiteId()).isEqualTo("basicos");
        assertThat(suiteScore.earned()).isEqualByComparingTo(new BigDecimal("80.00"));
        assertThat(suiteScore.max()).isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(suiteScore.passedTests()).isEqualTo(8);
        assertThat(suiteScore.totalTests()).isEqualTo(10);
    }

    @Test
    @DisplayName("Proportional suite counts a Class#method reported twice in discovered only once")
    void proportionalSuiteDeduplicatesDiscoveredTests() {
        final GradingConfig config = config(List.of(
                suite("basicos", 100, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS))));
        final List<TestRef> discovered = List.of(
                new TestRef(BASIC_TEST_CLASS, "m"),
                new TestRef(BASIC_TEST_CLASS, " m "),
                new TestRef(BASIC_TEST_CLASS, "n"));
        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(normalizedSuite("basicos", SuiteState.COMPLETED, discovered)),
                List.of(test("basicos", BASIC_TEST_CLASS, "m", TestStatus.PASSED),
                        test("basicos", BASIC_TEST_CLASS, "n", TestStatus.FAILED)));

        final ScoreResult score = ScoreCalculator.score(config, result);

        final SuiteScore suiteScore = score.suites().get(0);
        assertThat(suiteScore.totalTests()).isEqualTo(2);
        assertThat(suiteScore.passedTests()).isEqualTo(1);
        assertThat(suiteScore.earned()).isEqualByComparingTo(new BigDecimal("50.00"));
        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("50.00"));
    }

    @Test
    @DisplayName("All-or-nothing suite with 9 of 10 passed tests awards 0.00 points")
    void allOrNothingSuiteFailsIfOneTestFails() {
        final GradingSuite edgeSuite = suite("bordes", 60, ScoringMode.ALL_OR_NOTHING, List.of(EDGE_TEST_CLASS));
        final GradingConfig config = config(List.of(edgeSuite));

        final List<TestRef> discovered = new ArrayList<>();
        final List<NormalizedTest> tests = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            final String methodName = "edgeMethod" + i;
            discovered.add(new TestRef(EDGE_TEST_CLASS, methodName));
            final TestStatus status = (i < 9) ? TestStatus.PASSED : TestStatus.FAILED;
            tests.add(test("bordes", EDGE_TEST_CLASS, methodName, status));
        }

        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(normalizedSuite("bordes", SuiteState.COMPLETED, discovered)),
                tests
        );

        final ScoreResult score = ScoreCalculator.score(config, result);

        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(score.max()).isEqualByComparingTo(new BigDecimal("100.00"));
        final SuiteScore suiteScore = score.suites().get(0);
        assertThat(suiteScore.earned()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(suiteScore.max()).isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(suiteScore.passedTests()).isEqualTo(9);
        assertThat(suiteScore.totalTests()).isEqualTo(10);
    }

    @Test
    @DisplayName("All-or-nothing suite with 10 of 10 passed tests awards full 100.00 points")
    void allOrNothingSuiteAwardsFullPointsWhenAllPass() {
        final GradingSuite edgeSuite = suite("bordes", 60, ScoringMode.ALL_OR_NOTHING, List.of(EDGE_TEST_CLASS));
        final GradingConfig config = config(List.of(edgeSuite));

        final List<TestRef> discovered = new ArrayList<>();
        final List<NormalizedTest> tests = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            final String methodName = "edgeMethod" + i;
            discovered.add(new TestRef(EDGE_TEST_CLASS, methodName));
            tests.add(test("bordes", EDGE_TEST_CLASS, methodName, TestStatus.PASSED));
        }

        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(normalizedSuite("bordes", SuiteState.COMPLETED, discovered)),
                tests
        );

        final ScoreResult score = ScoreCalculator.score(config, result);

        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(score.max()).isEqualByComparingTo(new BigDecimal("100.00"));
        final SuiteScore suiteScore = score.suites().get(0);
        assertThat(suiteScore.earned()).isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(suiteScore.passedTests()).isEqualTo(10);
        assertThat(suiteScore.totalTests()).isEqualTo(10);
    }

    @Test
    @DisplayName("Non-passing statuses (FAILED, ERROR, SKIPPED) count as not passed")
    void nonPassingStatusesDoNotAwardPoints() {
        final GradingSuite suite = suite("s1", 40, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS));
        final GradingConfig config = config(List.of(suite));

        final List<TestRef> discovered = List.of(
                new TestRef(BASIC_TEST_CLASS, "m1"),
                new TestRef(BASIC_TEST_CLASS, "m2"),
                new TestRef(BASIC_TEST_CLASS, "m3"),
                new TestRef(BASIC_TEST_CLASS, "m4")
        );
        final List<NormalizedTest> tests = List.of(
                test("s1", BASIC_TEST_CLASS, "m1", TestStatus.PASSED),
                test("s1", BASIC_TEST_CLASS, "m2", TestStatus.FAILED),
                test("s1", BASIC_TEST_CLASS, "m3", TestStatus.ERROR),
                test("s1", BASIC_TEST_CLASS, "m4", TestStatus.SKIPPED)
        );

        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(normalizedSuite("s1", SuiteState.COMPLETED, discovered)),
                tests
        );

        final ScoreResult score = ScoreCalculator.score(config, result);

        // 1 of 4 passed -> 40 * (1/4) = 10.00
        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("25.00"));
        assertThat(score.max()).isEqualByComparingTo(new BigDecimal("100.00"));
        final SuiteScore suiteScore = score.suites().get(0);
        assertThat(suiteScore.passedTests()).isEqualTo(1);
        assertThat(suiteScore.totalTests()).isEqualTo(4);
    }

    @Test
    @DisplayName("Missing discovered tests are treated as NOT_RUN and count as not passed")
    void missingTestsCountAsNotRun() {
        final GradingSuite suite = suite("s1", 40, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS));
        final GradingConfig config = config(List.of(suite));

        final List<TestRef> discovered = List.of(
                new TestRef(BASIC_TEST_CLASS, "m1"),
                new TestRef(BASIC_TEST_CLASS, "m2"),
                new TestRef(BASIC_TEST_CLASS, "m3"),
                new TestRef(BASIC_TEST_CLASS, "m4")
        );
        // Only m1 and m2 were reported before timeout cutoff; m3 and m4 are missing from tests list
        final List<NormalizedTest> tests = List.of(
                test("s1", BASIC_TEST_CLASS, "m1", TestStatus.PASSED),
                test("s1", BASIC_TEST_CLASS, "m2", TestStatus.PASSED)
        );

        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(normalizedSuite("s1", SuiteState.TIMEOUT, discovered)),
                tests
        );

        final ScoreResult score = ScoreCalculator.score(config, result);

        // 2 of 4 passed -> 40 * (2/4) = 20.00
        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("50.00"));
        assertThat(score.max()).isEqualByComparingTo(new BigDecimal("100.00"));
        final SuiteScore suiteScore = score.suites().get(0);
        assertThat(suiteScore.passedTests()).isEqualTo(2);
        assertThat(suiteScore.totalTests()).isEqualTo(4);
    }

    @Test
    @DisplayName("Unselected tests in normalized result are ignored and do not alter scoring")
    void unselectedTestsAreIgnored() {
        final GradingSuite suite = suite("s1", 50, ScoringMode.ALL_OR_NOTHING, List.of(BASIC_TEST_CLASS));
        final GradingConfig config = config(List.of(suite));

        final List<TestRef> discovered = List.of(new TestRef(BASIC_TEST_CLASS, "onlyTest"));
        final List<NormalizedTest> tests = new ArrayList<>();
        tests.add(test("s1", BASIC_TEST_CLASS, "onlyTest", TestStatus.PASSED));

        // Add 100 extra tests from arbitrary unselected classes
        for (int i = 0; i < 100; i++) {
            tests.add(test("unknownSuite", "other.UnselectedTest", "otherMethod" + i, TestStatus.FAILED));
        }

        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(normalizedSuite("s1", SuiteState.COMPLETED, discovered)),
                tests
        );

        final ScoreResult score = ScoreCalculator.score(config, result);

        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(score.max()).isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(score.suites()).hasSize(1);
        assertThat(score.suites().get(0).passedTests()).isEqualTo(1);
        assertThat(score.suites().get(0).totalTests()).isEqualTo(1);
    }

    @Test
    @DisplayName("10,000 unselected entries in normalized result do not alter score (E4 spec acceptance criterion)")
    void tenThousandUnselectedEntriesDoNotChangeScore() {
        final GradingSuite propSuite = suite("basicos", 40, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS));
        final GradingSuite aonSuite = suite("bordes", 60, ScoringMode.ALL_OR_NOTHING, List.of(EDGE_TEST_CLASS));
        final GradingConfig config = config(List.of(propSuite, aonSuite));

        final List<TestRef> discoveredBasic = new ArrayList<>();
        final List<NormalizedTest> tests = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            final String methodName = "method" + i;
            discoveredBasic.add(new TestRef(BASIC_TEST_CLASS, methodName));
            final TestStatus status = (i < 8) ? TestStatus.PASSED : TestStatus.FAILED;
            tests.add(test("basicos", BASIC_TEST_CLASS, methodName, status));
        }

        final List<TestRef> discoveredEdge = List.of(
                new TestRef(EDGE_TEST_CLASS, "edgePass1"),
                new TestRef(EDGE_TEST_CLASS, "edgePass2")
        );
        tests.add(test("bordes", EDGE_TEST_CLASS, "edgePass1", TestStatus.PASSED));
        tests.add(test("bordes", EDGE_TEST_CLASS, "edgePass2", TestStatus.PASSED));

        // Inject 10,000 unselected entries from outside the grading configuration
        for (int i = 0; i < 10_000; i++) {
            tests.add(test("foreignSuite", "foreign.HostileTest", "foreignMethod" + i, TestStatus.FAILED));
        }

        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(
                        normalizedSuite("basicos", SuiteState.COMPLETED, discoveredBasic),
                        normalizedSuite("bordes", SuiteState.COMPLETED, discoveredEdge)
                ),
                tests
        );

        final ScoreResult score = ScoreCalculator.score(config, result);

        // basicos: 8/10 of 40 = 32.00; bordes: 2/2 of 60 = 60.00; total = 92.00
        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("92.00"));
        assertThat(score.max()).isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(score.suites()).hasSize(2);
        assertThat(score.suites().get(0).earned()).isEqualByComparingTo(new BigDecimal("32.00"));
        assertThat(score.suites().get(1).earned()).isEqualByComparingTo(new BigDecimal("60.00"));
    }

    @Test
    @DisplayName("Combined evaluation calculates proportional and all-or-nothing suites accurately")
    void combinedEvaluationWithProportionalAndAllOrNothing() {
        final GradingSuite basicSuite = suite("basicos", 40, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS));
        final GradingSuite edgeSuite = suite("bordes", 60, ScoringMode.ALL_OR_NOTHING, List.of(EDGE_TEST_CLASS));
        final GradingConfig config = config(List.of(basicSuite, edgeSuite));

        final List<TestRef> basicDiscovered = List.of(
                new TestRef(BASIC_TEST_CLASS, "t1"),
                new TestRef(BASIC_TEST_CLASS, "t2")
        );
        final List<TestRef> edgeDiscovered = List.of(
                new TestRef(EDGE_TEST_CLASS, "e1"),
                new TestRef(EDGE_TEST_CLASS, "e2")
        );

        // 1 of 2 passed in proportional (40 * 1/2 = 20.00)
        // 1 of 2 passed in all-or-nothing (fails -> 0.00)
        final List<NormalizedTest> tests = List.of(
                test("basicos", BASIC_TEST_CLASS, "t1", TestStatus.PASSED),
                test("basicos", BASIC_TEST_CLASS, "t2", TestStatus.FAILED),
                test("bordes", EDGE_TEST_CLASS, "e1", TestStatus.PASSED),
                test("bordes", EDGE_TEST_CLASS, "e2", TestStatus.FAILED)
        );

        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(
                        normalizedSuite("basicos", SuiteState.COMPLETED, basicDiscovered),
                        normalizedSuite("bordes", SuiteState.COMPLETED, edgeDiscovered)
                ),
                tests
        );

        final ScoreResult score = ScoreCalculator.score(config, result);

        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("20.00"));
        assertThat(score.max()).isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(score.suites().get(0).earned()).isEqualByComparingTo(new BigDecimal("20.00"));
        assertThat(score.suites().get(1).earned()).isEqualByComparingTo(new BigDecimal("0.00"));
    }

    @Test
    @DisplayName("Total earned score rounds to 2 decimal places using HALF_UP")
    void totalScoreRoundsToTwoDecimalPlaces() {
        // Suite 1: weight 10 of 20 = 50 points, 3 tests, 1 passed -> 50 * 1/3 = 16.6666... -> 16.67
        final GradingSuite suite1 = suite("s1", 10, ScoringMode.PROPORTIONAL, List.of("pkg.TestA"));
        // Suite 2: weight 10 of 20 = 50 points, 3 tests, 2 passed -> 50 * 2/3 = 33.3333... -> 33.33
        final GradingSuite suite2 = suite("s2", 10, ScoringMode.PROPORTIONAL, List.of("pkg.TestB"));
        final GradingConfig config = config(List.of(suite1, suite2));

        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(
                        normalizedSuite("s1", SuiteState.COMPLETED, List.of(
                                new TestRef("pkg.TestA", "t1"),
                                new TestRef("pkg.TestA", "t2"),
                                new TestRef("pkg.TestA", "t3")
                        )),
                        normalizedSuite("s2", SuiteState.COMPLETED, List.of(
                                new TestRef("pkg.TestB", "t1"),
                                new TestRef("pkg.TestB", "t2"),
                                new TestRef("pkg.TestB", "t3")
                        ))
                ),
                List.of(
                        test("s1", "pkg.TestA", "t1", TestStatus.PASSED),
                        test("s1", "pkg.TestA", "t2", TestStatus.FAILED),
                        test("s1", "pkg.TestA", "t3", TestStatus.FAILED),
                        test("s2", "pkg.TestB", "t1", TestStatus.PASSED),
                        test("s2", "pkg.TestB", "t2", TestStatus.PASSED),
                        test("s2", "pkg.TestB", "t3", TestStatus.FAILED)
                )
        );

        final ScoreResult score = ScoreCalculator.score(config, result);

        // s1: 16.67, s2: 33.33, total: 50.00 (16.6666 + 33.3333 = 49.9999.. rounded once)
        final SuiteScore s1 = score.suites().get(0);
        final SuiteScore s2 = score.suites().get(1);
        assertThat(s1.earned()).isEqualByComparingTo(new BigDecimal("16.67"));
        assertThat(s2.earned()).isEqualByComparingTo(new BigDecimal("33.33"));
        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("50.00"));
        assertThat(score.max()).isEqualByComparingTo(new BigDecimal("100.00"));
    }

    @Test
    @DisplayName("Empty suite with 0 discovered tests awards 0.00 without division by zero")
    void emptySuiteYieldsZeroWithoutDivisionByZero() {
        final GradingSuite propSuite = suite("propEmpty", 50, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS));
        final GradingSuite aonSuite = suite("aonEmpty", 50, ScoringMode.ALL_OR_NOTHING, List.of(EDGE_TEST_CLASS));
        final GradingConfig config = config(List.of(propSuite, aonSuite));

        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(
                        normalizedSuite("propEmpty", SuiteState.COMPLETED, List.of()),
                        normalizedSuite("aonEmpty", SuiteState.COMPLETED, List.of())
                ),
                List.of()
        );

        final ScoreResult score = ScoreCalculator.score(config, result);

        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(score.max()).isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(score.suites().get(0).earned()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(score.suites().get(0).totalTests()).isEqualTo(0);
        assertThat(score.suites().get(1).earned()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(score.suites().get(1).totalTests()).isEqualTo(0);
    }

    @Test
    @DisplayName("Suite with explicit method selection only evaluates specified methods")
    void suiteWithMethodSelectionFiltersProperly() {
        final GradingSuite suite = suiteWithMethods(
                "selectedMethodsSuite",
                50,
                ScoringMode.ALL_OR_NOTHING,
                List.of(EDGE_TEST_CLASS),
                List.of("nullInput", "emptyList")
        );
        final GradingConfig config = config(List.of(suite));

        final List<TestRef> discovered = List.of(
                new TestRef(EDGE_TEST_CLASS, "nullInput"),
                new TestRef(EDGE_TEST_CLASS, "emptyList"),
                new TestRef(EDGE_TEST_CLASS, "unselectedMethod")
        );
        final List<NormalizedTest> tests = List.of(
                test("selectedMethodsSuite", EDGE_TEST_CLASS, "nullInput", TestStatus.PASSED),
                test("selectedMethodsSuite", EDGE_TEST_CLASS, "emptyList", TestStatus.PASSED),
                test("selectedMethodsSuite", EDGE_TEST_CLASS, "unselectedMethod", TestStatus.FAILED)
        );

        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(normalizedSuite("selectedMethodsSuite", SuiteState.COMPLETED, discovered)),
                tests
        );

        final ScoreResult score = ScoreCalculator.score(config, result);

        // Even though unselectedMethod failed, both selected methods passed -> full 100 points awarded
        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(score.suites().get(0).passedTests()).isEqualTo(2);
        assertThat(score.suites().get(0).totalTests()).isEqualTo(2);
    }

    @Test
    @DisplayName("Suite ending in ERROR awards 0 points per runner contract")
    void suiteInErrorStateAwardsZeroPoints() {
        final GradingSuite suite = suite("errSuite", 50, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS));
        final GradingConfig config = config(List.of(suite));

        final List<TestRef> discovered = List.of(
                new TestRef(BASIC_TEST_CLASS, "m1"),
                new TestRef(BASIC_TEST_CLASS, "m2")
        );
        // Even if tests are reported, an ERROR suite cannot award points
        final List<NormalizedTest> tests = List.of(
                test("errSuite", BASIC_TEST_CLASS, "m1", TestStatus.PASSED),
                test("errSuite", BASIC_TEST_CLASS, "m2", TestStatus.PASSED)
        );

        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(normalizedSuite("errSuite", SuiteState.ERROR, discovered)),
                tests
        );

        final ScoreResult score = ScoreCalculator.score(config, result);

        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(score.suites().get(0).earned()).isEqualByComparingTo(new BigDecimal("0.00"));
    }

    @Test
    @DisplayName("Nested tests of a selected class count in totalTests and in the pass/fail result (Case 1)")
    void nestedTestsAreCountedInTheSuite() {
        final GradingConfig config = config(List.of(suiteWithMethods("s1", 60, ScoringMode.ALL_OR_NOTHING, List.of(BASIC_TEST_CLASS), null)));
        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(new NormalizedSuite("s1", SuiteState.COMPLETED, List.of(
                        new TestRef(BASIC_TEST_CLASS, "top"),
                        new TestRef(BASIC_TEST_CLASS + "$Edge", "e1"),
                        new TestRef(BASIC_TEST_CLASS + "$Edge", "e2")))),
                List.of(
                        new NormalizedTest("s1", BASIC_TEST_CLASS, "top", TestStatus.PASSED),
                        new NormalizedTest("s1", BASIC_TEST_CLASS + "$Edge", "e1", TestStatus.FAILED),
                        new NormalizedTest("s1", BASIC_TEST_CLASS + "$Edge", "e2", TestStatus.FAILED)));

        final SuiteScore s = ScoreCalculator.score(config, result).suites().get(0);

        assertThat(s.totalTests()).isEqualTo(3);
        assertThat(s.earned()).isEqualByComparingTo(new BigDecimal("0.00"));
    }

    @Test
    @DisplayName("Total earned score is the exact sum of suites rounded once to 2 decimal places (Case 2)")
    void totalIsTheExactSumRoundedOnce() {
        final List<GradingSuite> suites = new ArrayList<>();
        final List<NormalizedSuite> normalized = new ArrayList<>();
        final List<NormalizedTest> tests = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            final String id = "s" + i;
            suites.add(suiteWithMethods(id, 10, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS), null));
            normalized.add(new NormalizedSuite(id, SuiteState.COMPLETED, List.of(
                    new TestRef(BASIC_TEST_CLASS, "a"), new TestRef(BASIC_TEST_CLASS, "b"), new TestRef(BASIC_TEST_CLASS, "c"))));
            tests.add(new NormalizedTest(id, BASIC_TEST_CLASS, "a", TestStatus.PASSED));
            tests.add(new NormalizedTest(id, BASIC_TEST_CLASS, "b", TestStatus.FAILED));
            tests.add(new NormalizedTest(id, BASIC_TEST_CLASS, "c", TestStatus.FAILED));
        }

        final ScoreResult score = ScoreCalculator.score(
                config(suites), new NormalizedResult(Compilation.ok(), normalized, tests));

        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("33.33"));
    }

    @Test
    @DisplayName("Method named in select.methods that is not discovered counts as not passed (Case 3)")
    void selectedMethodMissingFromDiscoveredCountsAsNotPassed() {
        final GradingConfig config = config(List.of(
                suiteWithMethods("s1", 60, ScoringMode.ALL_OR_NOTHING, List.of(BASIC_TEST_CLASS), List.of("nullInput", "emptyList"))));
        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(new NormalizedSuite("s1", SuiteState.COMPLETED, List.of(new TestRef(BASIC_TEST_CLASS, "nullInput")))),
                List.of(new NormalizedTest("s1", BASIC_TEST_CLASS, "nullInput", TestStatus.PASSED)));

        final SuiteScore s = ScoreCalculator.score(config, result).suites().get(0);

        assertThat(s.totalTests()).isEqualTo(2);
        assertThat(s.earned()).isEqualByComparingTo(new BigDecimal("0.00"));
    }

    @Test
    @DisplayName("Null compilation in normalized result yields 0 earned points across all suites (HU-4.4 D13)")
    void nullCompilationYieldsZeroEarnedPointsAcrossAllSuites() {
        final GradingSuite suite = suite("s1", 60, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS));
        final GradingConfig config = config(List.of(suite));
        final NormalizedResult result = new NormalizedResult(
                null,
                List.of(normalizedSuite("s1", SuiteState.TIMEOUT, List.of(new TestRef(BASIC_TEST_CLASS, "m1")))),
                List.of(test("s1", BASIC_TEST_CLASS, "m1", TestStatus.PASSED))
        );

        final ScoreResult score = ScoreCalculator.score(config, result);

        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(score.max()).isEqualByComparingTo(new BigDecimal("100.00"));
    }

    @Test
    @DisplayName("Test with multiple entries containing a failure does not pass")
    void testWithConflictingEntriesDoesNotPass() {
        final GradingSuite suite = suite("s1", 60, ScoringMode.ALL_OR_NOTHING, List.of(BASIC_TEST_CLASS));
        final GradingConfig config = config(List.of(suite));
        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(normalizedSuite("s1", SuiteState.COMPLETED, List.of(new TestRef(BASIC_TEST_CLASS, "m1")))),
                List.of(
                        test("s1", BASIC_TEST_CLASS, "m1", TestStatus.FAILED),
                        test("s1", BASIC_TEST_CLASS, "m1", TestStatus.PASSED)
                )
        );

        final ScoreResult score = ScoreCalculator.score(config, result);

        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("0.00"));
        assertThat(score.suites().get(0).passedTests()).isEqualTo(0);
    }

    @Test
    @DisplayName("Method selection across multiple classes tracks missing methods per class")
    void multiClassMethodSelectionTracksMissingMethodsPerClass() {
        final String classA = "ej4.ClassA";
        final String classB = "ej4.ClassB";
        final GradingConfig config = config(List.of(
                suiteWithMethods("s1", 60, ScoringMode.ALL_OR_NOTHING,
                        List.of(classA, classB), List.of("commonMethod"))));

        // commonMethod is discovered and passed only in ClassA, not discovered in ClassB
        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(new NormalizedSuite("s1", SuiteState.COMPLETED, List.of(new TestRef(classA, "commonMethod")))),
                List.of(new NormalizedTest("s1", classA, "commonMethod", TestStatus.PASSED)));

        final SuiteScore s = ScoreCalculator.score(config, result).suites().get(0);

        assertThat(s.totalTests()).isEqualTo(2);
        assertThat(s.passedTests()).isEqualTo(1);
        assertThat(s.earned()).isEqualByComparingTo(new BigDecimal("0.00"));
    }

    // --- HU-4.2-T3: effective NOT_RUN status resolution ---

    @Test
    @DisplayName("evaluate() throws NullPointerException when arguments are null")
    void evaluateNullArgumentsThrowNullPointerException() {
        final GradingConfig config = config(List.of(suite("s1", 100, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS))));
        final NormalizedResult result = new NormalizedResult(Compilation.ok(), List.of(), List.of());

        assertThatThrownBy(() -> ScoreCalculator.evaluate(null, result))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("config must not be null");

        assertThatThrownBy(() -> ScoreCalculator.evaluate(config, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("result must not be null");
    }

    @Test
    @DisplayName("evaluate() returns one EvaluatedSuite per configured suite in configuration order")
    void evaluateReturnsOneEvaluatedSuitePerConfiguredSuiteInOrder() {
        final GradingSuite propSuite = suite("basicos", 40, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS));
        final GradingSuite aonSuite = suite("bordes", 60, ScoringMode.ALL_OR_NOTHING, List.of(EDGE_TEST_CLASS));
        final GradingConfig config = config(List.of(propSuite, aonSuite));

        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(
                        normalizedSuite("bordes", SuiteState.COMPLETED, List.of(new TestRef(EDGE_TEST_CLASS, "e1"))),
                        normalizedSuite("basicos", SuiteState.COMPLETED, List.of(new TestRef(BASIC_TEST_CLASS, "t1")))
                ),
                List.of(
                        test("basicos", BASIC_TEST_CLASS, "t1", TestStatus.PASSED),
                        test("bordes", EDGE_TEST_CLASS, "e1", TestStatus.PASSED)
                )
        );

        final List<EvaluatedSuite> evaluated = ScoreCalculator.evaluate(config, result);

        assertThat(evaluated).extracting(EvaluatedSuite::suiteId)
                .containsExactly("basicos", "bordes");
    }

    @Test
    @DisplayName("Selected test absent from tests[] is marked NOT_RUN (HU-4.2-T3)")
    void selectedTestAbsentFromResultsIsMarkedNotRun() {
        final GradingConfig config = config(List.of(suite("s1", 40, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS))));

        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(normalizedSuite("s1", SuiteState.COMPLETED, List.of(
                        new TestRef(BASIC_TEST_CLASS, "m1"),
                        new TestRef(BASIC_TEST_CLASS, "m2")))),
                List.of(test("s1", BASIC_TEST_CLASS, "m1", TestStatus.PASSED))
        );

        final EvaluatedSuite evaluated = ScoreCalculator.evaluate(config, result).get(0);

        assertThat(evaluated.tests()).containsExactly(
                new EvaluatedTest(BASIC_TEST_CLASS, "m1", TestStatus.PASSED),
                new EvaluatedTest(BASIC_TEST_CLASS, "m2", TestStatus.NOT_RUN)
        );
    }

    @Test
    @DisplayName("Method named in select.methods but not discovered is marked NOT_RUN (HU-4.2-T3)")
    void configuredMethodNotDiscoveredIsMarkedNotRun() {
        final GradingConfig config = config(List.of(
                suiteWithMethods("s1", 60, ScoringMode.ALL_OR_NOTHING,
                        List.of(BASIC_TEST_CLASS), List.of("m1", "m2", "m3"))));

        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(normalizedSuite("s1", SuiteState.COMPLETED, List.of(new TestRef(BASIC_TEST_CLASS, "m1")))),
                List.of(test("s1", BASIC_TEST_CLASS, "m1", TestStatus.PASSED))
        );

        final EvaluatedSuite evaluated = ScoreCalculator.evaluate(config, result).get(0);

        assertThat(evaluated.tests()).containsExactly(
                new EvaluatedTest(BASIC_TEST_CLASS, "m1", TestStatus.PASSED),
                new EvaluatedTest(BASIC_TEST_CLASS, "m2", TestStatus.NOT_RUN),
                new EvaluatedTest(BASIC_TEST_CLASS, "m3", TestStatus.NOT_RUN)
        );
    }

    @Test
    @DisplayName("Reported non-passing statuses are preserved in the effective evaluation")
    void reportedNonPassingStatusesArePreserved() {
        final GradingConfig config = config(List.of(suite("s1", 40, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS))));

        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(normalizedSuite("s1", SuiteState.COMPLETED, List.of(
                        new TestRef(BASIC_TEST_CLASS, "m1"),
                        new TestRef(BASIC_TEST_CLASS, "m2"),
                        new TestRef(BASIC_TEST_CLASS, "m3")))),
                List.of(
                        test("s1", BASIC_TEST_CLASS, "m1", TestStatus.FAILED),
                        test("s1", BASIC_TEST_CLASS, "m2", TestStatus.ERROR),
                        test("s1", BASIC_TEST_CLASS, "m3", TestStatus.SKIPPED)
                )
        );

        final EvaluatedSuite evaluated = ScoreCalculator.evaluate(config, result).get(0);

        assertThat(evaluated.tests()).containsExactly(
                new EvaluatedTest(BASIC_TEST_CLASS, "m1", TestStatus.FAILED),
                new EvaluatedTest(BASIC_TEST_CLASS, "m2", TestStatus.ERROR),
                new EvaluatedTest(BASIC_TEST_CLASS, "m3", TestStatus.SKIPPED)
        );
        assertThat(evaluated.passedTests()).isZero();
    }

    @Test
    @DisplayName("In an ERROR suite a reported PASSED is downgraded to NOT_RUN while failures are kept")
    void errorSuiteDowngradesPassedTestsToNotRun() {
        final GradingConfig config = config(List.of(suite("errSuite", 50, ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS))));

        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(normalizedSuite("errSuite", SuiteState.ERROR, List.of(
                        new TestRef(BASIC_TEST_CLASS, "m1"),
                        new TestRef(BASIC_TEST_CLASS, "m2")))),
                List.of(
                        test("errSuite", BASIC_TEST_CLASS, "m1", TestStatus.PASSED),
                        test("errSuite", BASIC_TEST_CLASS, "m2", TestStatus.FAILED)
                )
        );

        final EvaluatedSuite evaluated = ScoreCalculator.evaluate(config, result).get(0);

        assertThat(evaluated.tests()).containsExactly(
                new EvaluatedTest(BASIC_TEST_CLASS, "m1", TestStatus.NOT_RUN),
                new EvaluatedTest(BASIC_TEST_CLASS, "m2", TestStatus.FAILED)
        );
        assertThat(evaluated.passedTests()).isZero();
    }

    @Test
    @DisplayName("When compilation fails every selected test is marked NOT_RUN (HU-4.2-T3)")
    void compilationFailureMarksEverySelectedTestNotRun() {
        final GradingConfig config = config(List.of(
                suiteWithMethods("s1", 40, ScoringMode.PROPORTIONAL,
                        List.of(BASIC_TEST_CLASS), List.of("m1", "m2"))));

        final NormalizedResult result = new NormalizedResult(
                Compilation.failed(),
                List.of(normalizedSuite("s1", SuiteState.COMPLETED, List.of(
                        new TestRef(BASIC_TEST_CLASS, "m1"),
                        new TestRef(BASIC_TEST_CLASS, "m2")))),
                List.of(
                        test("s1", BASIC_TEST_CLASS, "m1", TestStatus.PASSED),
                        test("s1", BASIC_TEST_CLASS, "m2", TestStatus.PASSED)
                )
        );

        final EvaluatedSuite evaluated = ScoreCalculator.evaluate(config, result).get(0);

        assertThat(evaluated.tests()).containsExactly(
                new EvaluatedTest(BASIC_TEST_CLASS, "m1", TestStatus.NOT_RUN),
                new EvaluatedTest(BASIC_TEST_CLASS, "m2", TestStatus.NOT_RUN)
        );
        assertThat(evaluated.passedTests()).isZero();
    }

    @Test
    @DisplayName("Decimal points suite correctly calculates earned and max points")
    void decimalPointsSuiteCalculatesEarnedAndMaxPoints() {
        final GradingSuite suite1 = suite("s1", BigDecimal.valueOf(16.5), ScoringMode.PROPORTIONAL, List.of(BASIC_TEST_CLASS));
        final GradingSuite suite2 = suite("s2", BigDecimal.valueOf(33.5), ScoringMode.ALL_OR_NOTHING, List.of(EDGE_TEST_CLASS));
        final GradingConfig config = config(List.of(suite1, suite2));

        final NormalizedResult result = new NormalizedResult(
                Compilation.ok(),
                List.of(
                        normalizedSuite("s1", SuiteState.COMPLETED, List.of(
                                new TestRef(BASIC_TEST_CLASS, "t1"),
                                new TestRef(BASIC_TEST_CLASS, "t2"))),
                        normalizedSuite("s2", SuiteState.COMPLETED, List.of(
                                new TestRef(EDGE_TEST_CLASS, "tEdge")))
                ),
                List.of(
                        test("s1", BASIC_TEST_CLASS, "t1", TestStatus.PASSED),
                        test("s1", BASIC_TEST_CLASS, "t2", TestStatus.FAILED),
                        test("s2", EDGE_TEST_CLASS, "tEdge", TestStatus.PASSED)
                )
        );

        final ScoreResult score = ScoreCalculator.score(config, result);

        assertThat(score.suites()).hasSize(2);
        // weights 16.5 and 33.5 add up to 50: normalized to 33 and 67. suite1: 33 * 1 / 2 = 16.50
        final SuiteScore score1 = score.suites().get(0);
        assertThat(score1.suiteId()).isEqualTo("s1");
        assertThat(score1.max()).isEqualByComparingTo(BigDecimal.valueOf(33));
        assertThat(score1.earned()).isEqualByComparingTo(BigDecimal.valueOf(16.5));

        // suite2: all-or-nothing with 1/1 passed = 67
        final SuiteScore score2 = score.suites().get(1);
        assertThat(score2.suiteId()).isEqualTo("s2");
        assertThat(score2.max()).isEqualByComparingTo(BigDecimal.valueOf(67));
        assertThat(score2.earned()).isEqualByComparingTo(BigDecimal.valueOf(67));

        // total: 16.50 + 67.00 = 83.50 earned, 100.00 max
        assertThat(score.earned()).isEqualByComparingTo(BigDecimal.valueOf(83.5));
        assertThat(score.max()).isEqualByComparingTo(BigDecimal.valueOf(100));
    }

    // --- Relative weights normalized to 100 (#722) ---

    @Test
    @DisplayName("Equal weights over 3, 6 and 7 suites always give a total max of 100.00")
    void equalWeightsAlwaysNormalizeToHundred() {
        for (final int count : new int[] {3, 6, 7}) {
            final ScoreResult score = equalSuitesScore(count, count, ScoringMode.PROPORTIONAL);

            assertThat(score.max()).as("max for %d suites", count).isEqualByComparingTo("100.00");
            assertThat(score.earned()).as("earned for %d suites", count).isEqualByComparingTo("100.00");
        }
        // 100/3 = 33.33, 100/6 = 16.67, 100/7 = 14.29 per suite: the detail is rounded, the total is not.
        assertThat(equalSuitesScore(3, 3, ScoringMode.PROPORTIONAL).suites())
                .allSatisfy(s -> assertThat(s.max()).isEqualByComparingTo("33.33"));
        assertThat(equalSuitesScore(6, 6, ScoringMode.PROPORTIONAL).suites())
                .allSatisfy(s -> assertThat(s.max()).isEqualByComparingTo("16.67"));
        assertThat(equalSuitesScore(7, 7, ScoringMode.PROPORTIONAL).suites())
                .allSatisfy(s -> assertThat(s.max()).isEqualByComparingTo("14.29"));
    }

    @Test
    @DisplayName("Weights 1, 2 and 3 normalize to 16.67, 33.33 and 50.00 with a total max of 100.00")
    void unequalWeightsAreNormalized() {
        final ScoreResult score = weightedScore(
                List.of(BigDecimal.ONE, BigDecimal.valueOf(2), BigDecimal.valueOf(3)),
                ScoringMode.PROPORTIONAL, 1, 1, 1, 1);

        assertThat(score.suites().get(0).max()).isEqualByComparingTo("16.67");
        assertThat(score.suites().get(1).max()).isEqualByComparingTo("33.33");
        assertThat(score.suites().get(2).max()).isEqualByComparingTo("50.00");
        assertThat(score.max()).isEqualByComparingTo("100.00");
        assertThat(score.earned()).isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("Weights that already add up to 100 score exactly as before the normalization")
    void weightsAddingUpToHundredAreTheIdentity() {
        // Two tests per suite; passed 2, 1 and 0 -> 25 + 12.5 + 0, as develop computed with absolute points.
        final ScoreResult score = weightedScore(
                List.of(BigDecimal.valueOf(25), BigDecimal.valueOf(25), BigDecimal.valueOf(50)),
                ScoringMode.PROPORTIONAL, 2, 2, 1, 0);

        assertThat(score.suites().get(0).max()).isEqualByComparingTo("25.00");
        assertThat(score.suites().get(0).earned()).isEqualByComparingTo("25.00");
        assertThat(score.suites().get(1).max()).isEqualByComparingTo("25.00");
        assertThat(score.suites().get(1).earned()).isEqualByComparingTo("12.50");
        assertThat(score.suites().get(2).max()).isEqualByComparingTo("50.00");
        assertThat(score.suites().get(2).earned()).isEqualByComparingTo("0.00");
        assertThat(score.earned()).isEqualByComparingTo("37.50");
        assertThat(score.max()).isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("Partial pass in PROPORTIONAL: the total earned comes from the unrounded values")
    void proportionalPartialPassUsesUnroundedValues() {
        // 3 equal weights, 2 tests per suite, passed 2, 1 and 2: 100/3 * (1 + 0.5 + 1) = 83.3333... -> 83.33.
        final ScoreResult score = weightedScore(
                List.of(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE), ScoringMode.PROPORTIONAL, 2, 2, 1, 2);

        assertThat(score.suites().get(1).earned()).isEqualByComparingTo("16.67");
        assertThat(score.earned()).isEqualByComparingTo("83.33");
        assertThat(score.max()).isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("ALL_OR_NOTHING with equal weights awards the normalized value only when every test passes")
    void allOrNothingWithEqualWeights() {
        final ScoreResult score = weightedScore(
                List.of(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE), ScoringMode.ALL_OR_NOTHING, 2, 2, 1, 2);

        assertThat(score.suites().get(0).earned()).isEqualByComparingTo("33.33");
        assertThat(score.suites().get(1).earned()).isEqualByComparingTo("0.00");
        assertThat(score.suites().get(2).earned()).isEqualByComparingTo("33.33");
        // 2 * 100/3 = 66.6666... -> 66.67; adding the rounded details would give 66.66.
        assertThat(score.earned()).isEqualByComparingTo("66.67");
    }

    @Test
    @DisplayName("Equal weights with one failing suite earn 66.67, not 66.66 nor 66.68")
    void oneFailingSuiteEarnsSixtySixSixtySeven() {
        // 3 suites of weight 1, one test each, the third fails: 2 * (100 / 3) = 66.666666... -> 66.67 (HALF_UP, once).
        // Rounding each suite first gives 33.33 + 33.33 = 66.66; rounding each one up gives 33.34 + 33.34 = 66.68.
        final ScoreResult score = equalSuitesScore(3, 2, ScoringMode.PROPORTIONAL);

        assertThat(score.earned()).isEqualByComparingTo("66.67");
        assertThat(score.max()).isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("Decimal weights 0.5 and 1.5 normalize to 25.00 and 75.00")
    void decimalWeightsAreNormalized() {
        final ScoreResult score = weightedScore(
                List.of(new BigDecimal("0.5"), new BigDecimal("1.5")), ScoringMode.PROPORTIONAL, 1, 1, 1);

        assertThat(score.suites().get(0).max()).isEqualByComparingTo("25.00");
        assertThat(score.suites().get(1).max()).isEqualByComparingTo("75.00");
        assertThat(score.max()).isEqualByComparingTo("100.00");
        assertThat(score.earned()).isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("A config without suites keeps scoring 0.00 over 0.00")
    void noSuitesScoreZeroOverZero() {
        final ScoreResult score = ScoreCalculator.score(
                config(List.of()), new NormalizedResult(Compilation.ok(), List.of(), List.of()));

        assertThat(score.earned()).isEqualByComparingTo("0.00");
        assertThat(score.max()).isEqualByComparingTo("0.00");
    }

    // --- Helper fixture builders ---

    /** Builds {@code count} equal-weight suites of one test each; the first {@code passing} suites pass. */
    private static ScoreResult equalSuitesScore(final int count, final int passing, final ScoringMode mode) {
        final List<BigDecimal> weights = new ArrayList<>();
        final int[] passed = new int[count];
        for (int i = 0; i < count; i++) {
            weights.add(BigDecimal.ONE);
            passed[i] = i < passing ? 1 : 0;
        }
        return weightedScore(weights, mode, 1, passed);
    }

    /** One suite per weight; each suite has {@code testsPerSuite} tests and {@code passed[i]} of them pass. */
    private static ScoreResult weightedScore(final List<BigDecimal> weights, final ScoringMode mode,
                                             final int testsPerSuite, final int... passed) {
        final List<GradingSuite> suites = new ArrayList<>();
        final List<NormalizedSuite> normalized = new ArrayList<>();
        final List<NormalizedTest> tests = new ArrayList<>();
        for (int i = 0; i < weights.size(); i++) {
            final String id = "s" + i;
            final String clazz = "pkg.Test" + i;
            suites.add(suite(id, weights.get(i), mode, List.of(clazz)));
            final List<TestRef> discovered = new ArrayList<>();
            for (int t = 0; t < testsPerSuite; t++) {
                discovered.add(new TestRef(clazz, "t" + t));
                tests.add(test(id, clazz, "t" + t, t < passed[i] ? TestStatus.PASSED : TestStatus.FAILED));
            }
            normalized.add(normalizedSuite(id, SuiteState.COMPLETED, discovered));
        }
        return ScoreCalculator.score(config(suites), new NormalizedResult(Compilation.ok(), normalized, tests));
    }

    private static GradingSuite suite(final String id, final int points,
                                      final ScoringMode mode, final List<String> classes) {
        return new GradingSuite(id, id, points, new GradingSelect(classes), mode);
    }

    private static GradingSuite suite(final String id, final BigDecimal points,
                                      final ScoringMode mode, final List<String> classes) {
        return new GradingSuite(id, id, points, new GradingSelect(classes), mode);
    }

    private static GradingSuite suiteWithMethods(final String id, final int points,
                                                 final ScoringMode mode,
                                                 final List<String> classes,
                                                 final List<String> methods) {
        return new GradingSuite(id, id, points, new GradingSelect(classes, methods), mode);
    }

    private static GradingConfig config(final List<GradingSuite> suites) {
        return new GradingConfig(1, "java21-junit", "runner-image@sha256:abc", null, suites);
    }

    private static NormalizedSuite normalizedSuite(final String id, final SuiteState status,
                                                   final List<TestRef> discovered) {
        return new NormalizedSuite(id, status, discovered);
    }

    private static NormalizedTest test(final String suite, final String className,
                                       final String methodName, final TestStatus status) {
        return new NormalizedTest(suite, className, methodName, status);
    }
}
