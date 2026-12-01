package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSelectChecker.CheckedSelect;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSuiteChecker.CheckedSuite;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Checks the suite list: each suite, then the rules across suites.
 */
// HU-8.3-T3: overlaps are found by running GradingOverlapValidator on each
// pair of suites, so this class never restates its rules.
final class GradingSuiteListChecker {

    /** Param naming the index of the other suite. */
    private static final String OTHER_SUITE_INDEX = "otherSuiteIndex";

    /** Where the issues go. */
    private final GradingIssueCollector issues;

    /** How the names of the selections are written. */
    private final SelectorSyntax syntax;

    /** Lowercased ids reserved by deleted suites. */
    private final Set<String> retiredIds;

    /** Ids of suites that belong to a composition. */
    private final Set<String> compositionSuiteIds;

    /**
     * @param collector where the issues go
     */
    GradingSuiteListChecker(final GradingIssueCollector collector) {
        this(collector, SelectorSyntax.JAVA);
    }

    /**
     * @param collector where the issues go
     * @param selectorSyntax how the names of the selections are written
     */
    GradingSuiteListChecker(final GradingIssueCollector collector, final SelectorSyntax selectorSyntax) {
        this(collector, selectorSyntax, Set.of());
    }

    /**
     * @param collector where the issues go
     * @param selectorSyntax how the names of the selections are written
     * @param retired lowercased ids reserved by deleted suites
     */
    GradingSuiteListChecker(final GradingIssueCollector collector, final SelectorSyntax selectorSyntax,
                            final Set<String> retired) {
        this(collector, selectorSyntax, retired, Set.of());
    }

    /**
     * @param collector where the issues go
     * @param selectorSyntax how the names of the selections are written
     * @param retired lowercased ids reserved by deleted suites
     * @param compositionSuites ids of suites that belong to a composition
     */
    GradingSuiteListChecker(final GradingIssueCollector collector, final SelectorSyntax selectorSyntax,
                            final Set<String> retired, final Set<String> compositionSuites) {
        this.issues = collector;
        this.syntax = selectorSyntax;
        this.retiredIds = retired;
        this.compositionSuiteIds = compositionSuites != null ? compositionSuites : Set.of();
    }

    /**
     * @param suites the non-empty suite list
     */
    void check(final List<?> suites) {
        final List<CheckedSuite> checked = new ArrayList<>();
        for (int i = 0; i < suites.size(); i++) {
            if (suites.get(i) instanceof Map<?, ?> suite) {
                final Object idObj = suite.get("id");
                final SelectorSyntax suiteSyntax = (idObj instanceof String id
                        && compositionSuiteIds.contains(id.trim())) ? SelectorSyntax.ANY : syntax;
                checked.add(new GradingSuiteChecker(i, issues, suiteSyntax).check(suite));
            } else {
                issues.suite(i, "", suites.get(i) == null ? GradingRule.REQUIRED : GradingRule.INVALID_FORMAT);
            }
        }
        checkDuplicateIds(checked);
        if (checkTotals(checked)) {
            checkOverlaps(checked);
        }
    }

    private void checkDuplicateIds(final List<CheckedSuite> suites) {
        final Map<String, Integer> firstIndex = new HashMap<>();
        for (final CheckedSuite suite : suites) {
            if (suite.id() == null) {
                continue;
            }
            final Integer other = firstIndex.putIfAbsent(suite.id().toLowerCase(Locale.ROOT), suite.index());
            if (other != null) {
                issues.suite(suite.index(), "id", GradingRule.DUPLICATE_ID, Map.of(OTHER_SUITE_INDEX, other));
            } else if (retiredIds.contains(suite.id().toLowerCase(Locale.ROOT))) {
                issues.suite(suite.index(), "id", GradingRule.ID_RETIRED);
            }
        }
    }

    // Only suites whose selection has no issue take part; a suite that
    // conflicts with itself is not compared with the others. Runs only
    // within the total caps, as in the parser, which bounds the pairs.
    private void checkOverlaps(final List<CheckedSuite> suites) {
        final List<CheckedSuite> comparable = new ArrayList<>();
        final List<GradingSuite> models = new ArrayList<>();
        for (final CheckedSuite suite : suites) {
            if (suite.select() == null || !suite.select().clean()) {
                continue;
            }
            final GradingSuite model = model(suite);
            if (!reportedOverlap(suite, List.of(model), suite.index())) {
                comparable.add(suite);
                models.add(model);
            }
        }
        for (int j = 1; j < comparable.size(); j++) {
            for (int i = 0; i < j; i++) {
                if (reportedOverlap(comparable.get(j), List.of(models.get(i), models.get(j)),
                        comparable.get(i).index())) {
                    break;
                }
            }
        }
    }

    // Runs the overlap validator and, when it throws, reports OVERLAP on the
    // suite and field its exception names. Returns whether it reported one.
    private boolean reportedOverlap(final CheckedSuite suite, final List<GradingSuite> models, final int otherIndex) {
        try {
            GradingOverlapValidator.validate(models);
            return false;
        } catch (final InvalidGradingConfigurationException ex) {
            issues.suite(suite.index(), Objects.requireNonNullElse(ex.getField(), "select"),
                    GradingRule.OVERLAP, Map.of(OTHER_SUITE_INDEX, otherIndex));
            return true;
        }
    }

    private static GradingSuite model(final CheckedSuite suite) {
        final CheckedSelect select = suite.select();
        return new GradingSuite(suite.id(), null, suite.points(),
                new GradingSelect(select.classes(), select.methods()), null, null);
    }

    // Returns whether both totals are within their caps.
    private boolean checkTotals(final List<CheckedSuite> suites) {
        int classes = 0;
        int methods = 0;
        for (final CheckedSuite suite : suites) {
            if (suite.select() != null) {
                classes += suite.select().classCount();
                methods += suite.select().methodCount();
            }
        }
        final boolean classesFit = checkTotal(classes, GradingYamlParser.MAX_TOTAL_CLASSES, "total_classes");
        final boolean methodsFit = checkTotal(methods, GradingYamlParser.MAX_TOTAL_METHODS, "total_methods");
        return classesFit && methodsFit;
    }

    private boolean checkTotal(final int total, final int max, final String scope) {
        if (total > max) {
            issues.global(GradingRule.TOO_LONG, Map.of("max", max, "actual", total, "scope", scope));
            return false;
        }
        return true;
    }
}
