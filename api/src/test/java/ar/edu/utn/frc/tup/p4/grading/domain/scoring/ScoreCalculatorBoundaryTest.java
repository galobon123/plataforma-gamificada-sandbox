package ar.edu.utn.frc.tup.p4.grading.domain.scoring;

import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSelect;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.config.ScoringMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Boundaries of the grade: rounding, the maximum, and which executed test is credited to which suite.
 */
class ScoreCalculatorBoundaryTest {

    private static final String CLASS_A = "ej.A";

    @Test
    @DisplayName("Proportional earned points equal 100*passed/total (a single suite carries the whole weight) rounded half up, and never exceed the suite maximum")
    void proportionalEarnedMatchesTheExactQuotientForEveryPassedCount() {
        for (int points = 1; points <= 100; points += 3) {
            for (int total = 1; total <= 13; total++) {
                for (int passed = 0; passed <= total; passed++) {
                    final SuiteScore score = scoreOfOneSuite(points, total, passed);

                    final BigDecimal exact = BigDecimal.valueOf(100L * passed)
                            .divide(BigDecimal.valueOf(total), 30, RoundingMode.HALF_UP)
                            .setScale(2, RoundingMode.HALF_UP);
                    assertThat(score.earned()).as("%d points, %d of %d", points, passed, total)
                            .isEqualByComparingTo(exact);
                    assertThat(score.earned()).isLessThanOrEqualTo(score.max());
                }
            }
        }
    }

    @Test
    @DisplayName("The total is the exact sum rounded once, so a hundred suites of 1/3 do not lose their cents")
    void totalOfManyRepeatingDecimalsIsRoundedOnlyOnce() {
        final List<GradingSuite> suites = new ArrayList<>();
        final List<NormalizedSuite> normalized = new ArrayList<>();
        final List<NormalizedTest> executed = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            final String id = "s" + i;
            suites.add(suite(id, 1, ScoringMode.PROPORTIONAL, "ej.C" + i));
            normalized.add(new NormalizedSuite(id, SuiteState.COMPLETED, List.of(
                    new TestRef("ej.C" + i, "a"), new TestRef("ej.C" + i, "b"), new TestRef("ej.C" + i, "c"))));
            executed.add(new NormalizedTest(id, "ej.C" + i, "a", TestStatus.PASSED));
        }

        final ScoreResult score = ScoreCalculator.score(config(suites),
                new NormalizedResult(Compilation.ok(), normalized, executed));

        assertThat(score.suites()).allSatisfy(s -> assertThat(s.earned()).isEqualByComparingTo("0.33"));
        assertThat(score.earned()).isEqualByComparingTo("33.33");
        assertThat(score.max()).isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("A test that passed in another suite is not credited to this one")
    void testExecutedUnderAnotherSuiteIsNotCredited() {
        final GradingConfig config = config(List.of(suite("mine", 100, ScoringMode.ALL_OR_NOTHING, CLASS_A)));
        final NormalizedResult result = new NormalizedResult(Compilation.ok(),
                List.of(new NormalizedSuite("mine", SuiteState.COMPLETED, List.of(new TestRef(CLASS_A, "m")))),
                List.of(new NormalizedTest("other", CLASS_A, "m", TestStatus.PASSED)));

        final ScoreResult score = ScoreCalculator.score(config, result);

        assertThat(score.earned()).isEqualByComparingTo("0.00");
        assertThat(ScoreCalculator.evaluate(config, result).get(0).tests())
                .containsExactly(new EvaluatedTest(CLASS_A, "m", TestStatus.NOT_RUN));
    }

    @Test
    @DisplayName("Whitespace around class and method names does not hide an executed test")
    void paddedNamesStillMatchTheExecutedTest() {
        final GradingConfig config = config(List.of(suite("s", 10, ScoringMode.ALL_OR_NOTHING, CLASS_A)));
        final NormalizedResult discoveredPadded = new NormalizedResult(Compilation.ok(),
                List.of(new NormalizedSuite("s", SuiteState.COMPLETED, List.of(new TestRef(" ej.A ", " m ")))),
                List.of(new NormalizedTest("s", "ej.A", "m", TestStatus.PASSED)));
        final NormalizedResult executedPadded = new NormalizedResult(Compilation.ok(),
                List.of(new NormalizedSuite("s", SuiteState.COMPLETED, List.of(new TestRef("ej.A", "m")))),
                List.of(new NormalizedTest("s", " ej.A ", " m ", TestStatus.PASSED)));

        assertThat(ScoreCalculator.score(config, discoveredPadded).earned()).isEqualByComparingTo("100.00");
        assertThat(ScoreCalculator.score(config, executedPadded).earned()).isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("A configured class selects its nested classes but not a class that merely shares its prefix")
    void classSelectionStopsAtTheDollarBoundary() {
        final GradingConfig config = config(List.of(suite("s", 10, ScoringMode.PROPORTIONAL, CLASS_A)));
        final NormalizedResult result = new NormalizedResult(Compilation.ok(),
                List.of(new NormalizedSuite("s", SuiteState.COMPLETED, List.of(
                        new TestRef("ej.A", "own"),
                        new TestRef("ej.A$Inner", "nested"),
                        new TestRef("ej.AB", "sibling")))),
                List.of(new NormalizedTest("s", "ej.A", "own", TestStatus.PASSED)));

        final EvaluatedSuite evaluated = ScoreCalculator.evaluate(config, result).get(0);

        assertThat(evaluated.tests()).extracting(EvaluatedTest::className)
                .containsExactly("ej.A", "ej.A$Inner");
    }

    @Test
    @DisplayName("A discovered method with padding matches its configured method once, without a phantom NOT_RUN twin")
    void paddedDiscoveredMethodIsNotAppendedAgainAsMissing() {
        final GradingConfig config = config(List.of(new GradingSuite("s", "s", 10,
                new GradingSelect(List.of(CLASS_A), List.of("m")), ScoringMode.PROPORTIONAL)));
        final NormalizedResult result = new NormalizedResult(Compilation.ok(),
                List.of(new NormalizedSuite("s", SuiteState.COMPLETED, List.of(new TestRef(CLASS_A, " m ")))),
                List.of(new NormalizedTest("s", CLASS_A, "m", TestStatus.PASSED)));

        final SuiteScore score = ScoreCalculator.score(config, result).suites().get(0);

        assertThat(score.totalTests()).isEqualTo(1);
        assertThat(score.earned()).isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("A suite without points has a maximum of zero and earns nothing even if every test passes")
    void suiteWithoutPointsEarnsAndWeighsNothing() {
        final GradingConfig config = config(List.of(
                new GradingSuite("s", "s", null, new GradingSelect(List.of(CLASS_A)), ScoringMode.PROPORTIONAL)));
        final NormalizedResult result = new NormalizedResult(Compilation.ok(),
                List.of(new NormalizedSuite("s", SuiteState.COMPLETED, List.of(new TestRef(CLASS_A, "m")))),
                List.of(new NormalizedTest("s", CLASS_A, "m", TestStatus.PASSED)));

        final ScoreResult score = ScoreCalculator.score(config, result);

        assertThat(score.earned()).isEqualByComparingTo("0.00");
        assertThat(score.max()).isEqualByComparingTo("0.00");
    }

    private static SuiteScore scoreOfOneSuite(final int points, final int total, final int passed) {
        final List<TestRef> discovered = IntStream.range(0, total).mapToObj(i -> new TestRef(CLASS_A, "m" + i)).toList();
        final List<NormalizedTest> executed = IntStream.range(0, passed)
                .mapToObj(i -> new NormalizedTest("s", CLASS_A, "m" + i, TestStatus.PASSED)).toList();
        final NormalizedResult result = new NormalizedResult(Compilation.ok(),
                List.of(new NormalizedSuite("s", SuiteState.COMPLETED, discovered)), executed);

        return ScoreCalculator.score(config(List.of(suite("s", points, ScoringMode.PROPORTIONAL, CLASS_A))), result)
                .suites().get(0);
    }

    private static GradingSuite suite(final String id, final int points, final ScoringMode mode,
                                      final String className) {
        return new GradingSuite(id, id, points, new GradingSelect(List.of(className)), mode);
    }

    private static GradingConfig config(final List<GradingSuite> suites) {
        return new GradingConfig(1, "java21-junit", null, null, suites);
    }
}
