package ar.edu.utn.frc.tup.p4.grading.domain.scoring;

import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSelect;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.config.ScoringMode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Pure domain service for calculating test scores from normalized execution outcomes.
 */
@SuppressWarnings("PMD.GodClass")
public final class ScoreCalculator {

    /** Intermediate scale used for division precision before final rounding. */
    private static final int INTERMEDIATE_SCALE = 10;

    /** Scale of the weight normalization, high enough that its rounding never reaches the 2 decimals of the output. */
    private static final int NORMALIZATION_SCALE = 20;

    private ScoreCalculator() {
        // Utility class
    }

    /**
     * Evaluates grading configuration against normalized test results and calculates earned scores.
     *
     * @param config validated grading configuration containing suite definitions and scoring modes
     * @param result normalized runner test outcome
     * @return calculated score result containing earned and max points per suite and total
     */
    public static ScoreResult score(final GradingConfig config, final NormalizedResult result) {
        Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(result, "result must not be null");

        final List<GradingSuite> suites = configuredSuites(config);
        final List<SuiteScore> suiteScores = new ArrayList<>(suites.size());

        BigDecimal unroundedTotalEarned = BigDecimal.ZERO;
        BigDecimal unroundedTotalMax = BigDecimal.ZERO;
        final BigDecimal weightSum = weightSum(suites);

        for (final GradingSuite configuredSuite : suites) {
            final ScoredSuite scored = scoreSuite(configuredSuite, weightSum, result);
            suiteScores.add(scored.score());
            unroundedTotalEarned = unroundedTotalEarned.add(scored.rawEarned());
            unroundedTotalMax = unroundedTotalMax.add(scored.rawMax());
        }

        final BigDecimal totalEarned = unroundedTotalEarned.setScale(SuiteScore.SCALE, RoundingMode.HALF_UP);
        final BigDecimal totalMax = unroundedTotalMax.setScale(SuiteScore.SCALE, RoundingMode.HALF_UP);

        return new ScoreResult(totalEarned, totalMax, suiteScores);
    }

    /**
     * Resolves every test selected by each configured suite to its effective status (HU-4.2-T3).
     *
     * <p>A selected test that does not appear in the normalized result is marked
     * {@link TestStatus#NOT_RUN}, which is exactly how it counts as not approved. When the submission
     * does not compile, or the suite failed, no selected test can pass, so every one of its tests is
     * marked {@link TestStatus#NOT_RUN}. One entry is returned per configured suite, in configuration
     * order.
     *
     * @param config validated grading configuration containing suite definitions
     * @param result normalized runner test outcome
     * @return per-suite selected tests with their effective status
     */
    public static List<EvaluatedSuite> evaluate(final GradingConfig config, final NormalizedResult result) {
        Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(result, "result must not be null");

        final List<GradingSuite> suites = configuredSuites(config);
        final List<EvaluatedSuite> evaluated = new ArrayList<>(suites.size());
        for (final GradingSuite configuredSuite : suites) {
            evaluated.add(evaluateSuite(configuredSuite, result));
        }
        return evaluated;
    }

    private static List<GradingSuite> configuredSuites(final GradingConfig config) {
        return config.getSuites() != null ? config.getSuites() : List.of();
    }

    private static BigDecimal weightSum(final List<GradingSuite> suites) {
        BigDecimal sum = BigDecimal.ZERO;
        for (final GradingSuite suite : suites) {
            if (suite.getPoints() != null) {
                sum = sum.add(suite.getPoints());
            }
        }
        return sum;
    }

    // The points of a suite are a relative weight: its value out of TARGET_TOTAL is weight / sum(weights) * 100.
    private static BigDecimal normalize(final BigDecimal weight, final BigDecimal weightSum) {
        if (weightSum.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        return weight.multiply(SuiteScore.TARGET_TOTAL)
                .divide(weightSum, NORMALIZATION_SCALE, RoundingMode.HALF_UP);
    }

    private static ScoredSuite scoreSuite(final GradingSuite configuredSuite, final BigDecimal weightSum,
                                          final NormalizedResult result) {
        final String suiteId = configuredSuite.getId();
        final BigDecimal weight = configuredSuite.getPoints() != null ? configuredSuite.getPoints() : BigDecimal.ZERO;
        final BigDecimal points = normalize(weight, weightSum);
        final BigDecimal maxPoints = points.setScale(SuiteScore.SCALE, RoundingMode.HALF_UP);

        final EvaluatedSuite evaluated = evaluateSuite(configuredSuite, result);
        final int totalTests = evaluated.tests().size();
        final int passedTests = evaluated.passedTests();

        // An empty suite scores zero: proportional would divide by zero and all-or-nothing would
        // otherwise award every point on an empty selection (HU-4.4 D7, E4 open question).
        if (totalTests == 0) {
            return new ScoredSuite(new SuiteScore(suiteId, BigDecimal.ZERO, maxPoints, 0, 0),
                    BigDecimal.ZERO, points);
        }

        final BigDecimal rawEarned = calculateEarnedPointsRaw(
                configuredSuite.getScoring(), points, passedTests, totalTests);
        final BigDecimal earned = rawEarned.setScale(SuiteScore.SCALE, RoundingMode.HALF_UP);

        return new ScoredSuite(
                new SuiteScore(suiteId, earned, maxPoints, passedTests, totalTests),
                rawEarned, points);
    }

    private static EvaluatedSuite evaluateSuite(final GradingSuite configuredSuite,
                                                final NormalizedResult result) {
        final String suiteId = configuredSuite.getId();
        final NormalizedSuite normalizedSuite = findNormalizedSuite(suiteId, result.suites());
        final boolean compilationOk = result.isCompiled();
        final boolean errorSuite = normalizedSuite != null && normalizedSuite.status() == SuiteState.ERROR;

        final List<EvaluatedTest> tests = new ArrayList<>();
        for (final TestRef selected : resolveSelectedTests(configuredSuite.getSelect(), normalizedSuite)) {
            final TestStatus status = resolveEffectiveStatus(
                    suiteId, selected, compilationOk, errorSuite, result.tests());
            tests.add(new EvaluatedTest(selected.className(), selected.methodName(), status));
        }
        return new EvaluatedSuite(suiteId, tests);
    }

    private static TestStatus resolveEffectiveStatus(final String suiteId,
                                                     final TestRef testRef,
                                                     final boolean compilationOk,
                                                     final boolean errorSuite,
                                                     final List<NormalizedTest> executedTests) {
        if (!compilationOk) {
            // A submission that does not compile never runs its tests.
            return TestStatus.NOT_RUN;
        }
        boolean present = false;
        for (final NormalizedTest executed : executedTests) {
            if (!matchesExecutedTest(suiteId, testRef, executed)) {
                continue;
            }
            present = true;
            if (!executed.status().isPassed()) {
                return executed.status();
            }
        }
        if (!present) {
            return TestStatus.NOT_RUN;
        }
        // A test reported PASSED cannot approve in an ERROR suite (runner contract, E4).
        return errorSuite ? TestStatus.NOT_RUN : TestStatus.PASSED;
    }

    private static boolean matchesExecutedTest(final String suiteId,
                                               final TestRef testRef,
                                               final NormalizedTest executed) {
        return suiteId.equals(executed.suite())
                && testRef.className().trim().equals(executed.className().trim())
                && testRef.methodName().trim().equals(executed.methodName().trim());
    }

    private static NormalizedSuite findNormalizedSuite(final String suiteId,
                                                       final List<NormalizedSuite> suites) {
        if (suites == null) {
            return null;
        }
        for (final NormalizedSuite suite : suites) {
            if (suite != null && suiteId.equals(suite.id())) {
                return suite;
            }
        }
        return null;
    }

    private static List<TestRef> resolveSelectedTests(final GradingSelect select,
                                                      final NormalizedSuite normalizedSuite) {
        if (select == null) {
            return List.of();
        }
        final List<TestRef> selected = new ArrayList<>();
        final Set<String> matchedClassMethods = new HashSet<>();

        collectMatchingDiscovered(select, normalizedSuite, selected, matchedClassMethods);
        appendMissingConfiguredMethods(select, matchedClassMethods, selected);

        return selected;
    }

    private static void collectMatchingDiscovered(final GradingSelect select,
                                                  final NormalizedSuite normalizedSuite,
                                                  final List<TestRef> selected,
                                                  final Set<String> matchedClassMethods) {
        if (normalizedSuite == null || normalizedSuite.discovered() == null) {
            return;
        }
        final Set<String> seen = new HashSet<>();
        for (final TestRef ref : normalizedSuite.discovered()) {
            if (matchesSelection(ref, select) && seen.add(discoveredKey(ref))) {
                selected.add(ref);
                if (ref.methodName() != null) {
                    final String matchedClass = findMatchingConfiguredClass(ref.className(), select.getClasses());
                    if (matchedClass != null) {
                        matchedClassMethods.add(matchedClass + "#" + ref.methodName().trim());
                    }
                }
            }
        }
    }

    private static String discoveredKey(final TestRef ref) {
        final String method = ref.methodName() == null ? "" : ref.methodName().trim();
        return ref.className().trim() + "#" + method;
    }

    private static void appendMissingConfiguredMethods(final GradingSelect select,
                                                       final Set<String> matchedClassMethods,
                                                       final List<TestRef> selected) {
        final List<String> configuredMethods = select.getMethods();
        final List<String> configuredClasses = select.getClasses();
        if (configuredMethods == null || configuredMethods.isEmpty()
                || configuredClasses == null || configuredClasses.isEmpty()) {
            return;
        }
        for (final String clazz : configuredClasses) {
            appendMissingMethodsForClass(clazz, configuredMethods, matchedClassMethods, selected);
        }
    }

    private static void appendMissingMethodsForClass(final String clazz,
                                                     final List<String> configuredMethods,
                                                     final Set<String> matchedClassMethods,
                                                     final List<TestRef> selected) {
        if (clazz == null) {
            return;
        }
        final String trimmedClass = clazz.trim();
        for (final String method : configuredMethods) {
            if (method != null && !matchedClassMethods.contains(trimmedClass + "#" + method.trim())) {
                selected.add(new TestRef(trimmedClass, method.trim()));
            }
        }
    }

    private static boolean matchesSelection(final TestRef testRef, final GradingSelect select) {
        if (select == null || testRef == null) {
            return false;
        }
        return matchesClass(testRef.className(), select.getClasses())
                && matchesMethod(testRef.methodName(), select.getMethods());
    }

    private static boolean matchesClass(final String className, final List<String> classes) {
        return findMatchingConfiguredClass(className, classes) != null;
    }

    private static String findMatchingConfiguredClass(final String className, final List<String> classes) {
        if (classes == null || className == null) {
            return null;
        }
        final String trimmedClassName = className.trim();
        for (final String clazz : classes) {
            if (clazz != null) {
                final String trimmedClazz = clazz.trim();
                if (trimmedClassName.equals(trimmedClazz)
                        || trimmedClassName.startsWith(trimmedClazz + "$")) {
                    return trimmedClazz;
                }
            }
        }
        return null;
    }

    private static boolean matchesMethod(final String methodName, final List<String> methods) {
        if (methods == null || methods.isEmpty()) {
            return true;
        }
        if (methodName == null) {
            return false;
        }
        final String trimmedMethod = methodName.trim();
        for (final String method : methods) {
            if (method != null && method.trim().equals(trimmedMethod)) {
                return true;
            }
        }
        return false;
    }

    private static BigDecimal calculateEarnedPointsRaw(final ScoringMode mode,
                                                       final BigDecimal points,
                                                       final int passedTests,
                                                       final int totalTests) {
        if (mode == ScoringMode.ALL_OR_NOTHING) {
            if (passedTests == totalTests) {
                return points;
            }
            return BigDecimal.ZERO;
        }

        // Default or PROPORTIONAL: points * passed / total
        final BigDecimal passedBd = BigDecimal.valueOf(passedTests);
        final BigDecimal totalBd = BigDecimal.valueOf(totalTests);

        return points.multiply(passedBd)
                .divide(totalBd, INTERMEDIATE_SCALE, RoundingMode.HALF_UP);
    }

    private record ScoredSuite(SuiteScore score, BigDecimal rawEarned, BigDecimal rawMax) {
    }
}
