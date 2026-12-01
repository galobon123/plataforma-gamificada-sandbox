package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSelectChecker.CheckedSelect;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Checks the fields of one suite with the rules of {@link GradingSuite} and
 * of {@link GradingYamlParser}.
 */
final class GradingSuiteChecker {

    /** Scoring models a suite accepts, as written in the YAML. */
    private static final List<String> SCORING_VALUES = Arrays.stream(ScoringMode.values())
            .map(ScoringMode::getValue).toList();

    /** Visibilities a suite accepts, as written in the YAML. */
    private static final List<String> VISIBILITY_VALUES = Arrays.stream(SuiteVisibility.values())
            .map(SuiteVisibility::getValue).toList();

    /** Field of the suite id. */
    private static final String ID = "id";

    /** Field of the suite points. */
    private static final String POINTS = "points";

    /** Param naming the accepted values. */
    private static final String ALLOWED = "allowed";

    /** Zero-based index of the suite. */
    private final int index;

    /** Where the issues go. */
    private final GradingIssueCollector issues;

    /** How the names of the selection are written. */
    private final SelectorSyntax syntax;

    /**
     * @param suiteIndex zero-based index of the suite
     * @param collector where the issues go
     */
    GradingSuiteChecker(final int suiteIndex, final GradingIssueCollector collector) {
        this(suiteIndex, collector, SelectorSyntax.JAVA);
    }

    /**
     * @param suiteIndex zero-based index of the suite
     * @param collector where the issues go
     * @param selectorSyntax how the names of the selection are written
     */
    GradingSuiteChecker(final int suiteIndex, final GradingIssueCollector collector,
                        final SelectorSyntax selectorSyntax) {
        this.index = suiteIndex;
        this.issues = collector;
        this.syntax = selectorSyntax;
    }

    /**
     * @param suite the suite mapping
     * @return what the checks across suites need
     */
    CheckedSuite check(final Map<?, ?> suite) {
        for (final Object key : suite.keySet()) {
            if (!GradingYamlParser.ALLOWED_SUITE_KEYS.contains(String.valueOf(key))) {
                issues.suite(index, String.valueOf(key), GradingRule.UNKNOWN_KEY);
            }
        }
        final String id = checkId(suite.get(ID));
        checkName(suite.get("name"));
        final BigDecimal points = checkPoints(suite.get(POINTS));
        checkScoring(suite.get("scoring"));
        checkVisibility(suite.get("visibility"));
        final CheckedSelect select = new GradingSelectChecker(index, issues, syntax).check(suite.get("select"));
        return new CheckedSuite(index, id, points, select);
    }

    // Returns the trimmed id, even an invalid one, for the duplicate check.
    private String checkId(final Object raw) {
        if (!(raw instanceof String text) || text.isBlank()) {
            issues.suite(index, ID, requiredOrFormat(raw));
            return null;
        }
        final String id = text.trim();
        if (id.length() > GradingSuite.MAX_ID_LENGTH) {
            issues.suite(index, ID, GradingRule.TOO_LONG, Map.of("max", GradingSuite.MAX_ID_LENGTH));
        } else if (!GradingSuite.isValidIdFormat(id)) {
            issues.suite(index, ID, GradingRule.INVALID_FORMAT);
        }
        return id;
    }

    private void checkName(final Object raw) {
        if (!(raw instanceof String text) || text.isBlank()) {
            issues.suite(index, "name", requiredOrFormat(raw));
        } else if (text.codePointCount(0, text.length()) > GradingSuite.MAX_NAME_LENGTH) {
            issues.suite(index, "name", GradingRule.TOO_LONG, Map.of("max", GradingSuite.MAX_NAME_LENGTH));
        }
    }

    // Returns the points when they are a positive number, null otherwise.
    private BigDecimal checkPoints(final Object raw) {
        if (raw == null) {
            issues.suite(index, POINTS, GradingRule.REQUIRED);
            return null;
        }
        final BigDecimal points = GradingConfigValidator.convertToPoints(raw);
        if (points == null) {
            issues.suite(index, POINTS, GradingRule.INVALID_FORMAT);
            return null;
        }
        if (points.compareTo(BigDecimal.ZERO) <= 0) {
            issues.suite(index, POINTS, GradingRule.NON_POSITIVE, Map.of("min", 1));
            return null;
        }
        return points;
    }

    private void checkScoring(final Object raw) {
        if (raw == null) {
            issues.suite(index, "scoring", GradingRule.REQUIRED);
        } else if (!(raw instanceof String text) || !ScoringMode.isValid(text)) {
            issues.suite(index, "scoring", GradingRule.UNKNOWN_SCORING, Map.of(ALLOWED, SCORING_VALUES));
        }
    }

    // An absent or null visibility is the default one.
    private void checkVisibility(final Object raw) {
        if (raw != null && !(raw instanceof String text && SuiteVisibility.isValid(text))) {
            issues.suite(index, "visibility", GradingRule.UNKNOWN_VISIBILITY, Map.of(ALLOWED, VISIBILITY_VALUES));
        }
    }

    private static GradingRule requiredOrFormat(final Object raw) {
        return raw == null || raw instanceof String ? GradingRule.REQUIRED : GradingRule.INVALID_FORMAT;
    }

    /**
     * @param index zero-based index of the suite
     * @param id the trimmed id; null when missing or not text
     * @param points the points; null when they have an issue
     * @param select the selection; null when there is no selection map
     */
    record CheckedSuite(int index, String id, BigDecimal points, CheckedSelect select) {
    }
}
