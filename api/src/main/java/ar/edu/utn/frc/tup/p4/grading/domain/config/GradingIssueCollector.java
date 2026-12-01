package ar.edu.utn.frc.tup.p4.grading.domain.config;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Collects the issues of one draft and returns them in report order.
 */
// HU-8.3-T3: root issues first in the order they were added (the YAML order),
// then suites by index and, inside a suite, by field; global issues last.
// Only the first issue of each (field, rule) pair is kept.
final class GradingIssueCollector {

    /** Section of the issues at the root of the draft. */
    private static final int ROOT_SECTION = 0;

    /** Section of the issues of one suite. */
    private static final int SUITE_SECTION = 1;

    /** Section of the issues of the whole suite list. */
    private static final int GLOBAL_SECTION = 2;

    /** Rank of a suite field the order does not name, such as an unknown key. */
    private static final int OTHER_FIELD_RANK = 9;

    /** Position of each suite field inside its suite; "" is the suite itself. */
    private static final Map<String, Integer> SUITE_FIELD_RANKS = Map.of(
            "", 0, "id", 1, "name", 2, "points", 3, "scoring", 4, "visibility", 5,
            "select", 6, "select.classes", 7, "select.methods", 8);

    /** Issues in the order they were added. */
    private final List<Entry> entries;

    /**
     * Starts with no issues.
     */
    GradingIssueCollector() {
        this.entries = new ArrayList<>();
    }

    /**
     * @param index zero-based index of the suite
     * @param relativeField the field inside the suite; empty for the suite itself
     * @return the YAML path, such as {@code suites[1].points}
     */
    static String suitePath(final int index, final String relativeField) {
        final String suite = "suites[" + index + "]";
        return relativeField.isEmpty() ? suite : suite + "." + relativeField;
    }

    /**
     * @param field the root field
     * @param rule the broken rule
     */
    void root(final String field, final GradingRule rule) {
        root(field, rule, Map.of());
    }

    /**
     * @param field the root field
     * @param rule the broken rule
     * @param params the bounds of the rule
     */
    void root(final String field, final GradingRule rule, final Map<String, Object> params) {
        add(ROOT_SECTION, 0, 0, new GradingIssue(field, rule, params));
    }

    /**
     * @param index zero-based index of the suite
     * @param relativeField the field inside the suite; empty for the suite itself
     * @param rule the broken rule
     */
    void suite(final int index, final String relativeField, final GradingRule rule) {
        suite(index, relativeField, rule, Map.of());
    }

    /**
     * @param index zero-based index of the suite
     * @param relativeField the field inside the suite; empty for the suite itself
     * @param rule the broken rule
     * @param params the bounds of the rule
     */
    void suite(final int index, final String relativeField, final GradingRule rule,
               final Map<String, Object> params) {
        final int rank = SUITE_FIELD_RANKS.getOrDefault(relativeField, OTHER_FIELD_RANK);
        add(SUITE_SECTION, index, rank, new GradingIssue(suitePath(index, relativeField), rule, params));
    }

    /**
     * @param rule the broken rule, reported on the whole suite list
     * @param params the bounds of the rule
     */
    void global(final GradingRule rule, final Map<String, Object> params) {
        add(GLOBAL_SECTION, 0, 0, new GradingIssue("suites", rule, params));
    }

    /**
     * @return the issues in report order, one per field and rule
     */
    GradingCheckReport report() {
        final Set<String> seen = new HashSet<>();
        final List<GradingIssue> issues = entries.stream()
                .sorted(Comparator.comparingInt(Entry::section)
                        .thenComparingInt(Entry::index)
                        .thenComparingInt(Entry::rank)
                        .thenComparingInt(Entry::sequence))
                .map(Entry::issue)
                .filter(issue -> seen.add(issue.field() + "\n" + issue.rule()))
                .toList();
        return new GradingCheckReport(issues);
    }

    private void add(final int section, final int index, final int rank, final GradingIssue issue) {
        entries.add(new Entry(section, index, rank, entries.size(), issue));
    }

    /**
     * @param section root, suite or global
     * @param index the suite index; 0 outside a suite
     * @param rank the position of the field inside its suite
     * @param sequence the order in which the issue was added
     * @param issue the issue
     */
    private record Entry(int section, int index, int rank, int sequence, GradingIssue issue) {
    }
}
