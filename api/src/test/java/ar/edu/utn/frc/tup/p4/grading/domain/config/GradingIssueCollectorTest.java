package ar.edu.utn.frc.tup.p4.grading.domain.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The report order is part of the contract: clients render the issues top to bottom. */
class GradingIssueCollectorTest {

    private static List<String> fields(final GradingIssueCollector collector) {
        return collector.report().issues().stream().map(GradingIssue::field).toList();
    }

    @Test
    void noIssuesGivesAnEmptyReport() {
        assertThat(new GradingIssueCollector().report().issues()).isEmpty();
    }

    @Test
    void suitePathIsTheYamlPathOfTheField() {
        assertThat(GradingIssueCollector.suitePath(2, "")).isEqualTo("suites[2]");
        assertThat(GradingIssueCollector.suitePath(0, "select.classes")).isEqualTo("suites[0].select.classes");
    }

    @Test
    void rootIssuesComeFirstThenSuitesThenGlobalWhateverTheInsertionOrder() {
        final GradingIssueCollector collector = new GradingIssueCollector();
        collector.global(GradingRule.TOO_LONG, Map.of("scope", "total_classes"));
        collector.suite(0, "id", GradingRule.REQUIRED);
        collector.root("schema_version", GradingRule.REQUIRED);

        assertThat(fields(collector)).containsExactly("schema_version", "suites[0].id", "suites");
    }

    @Test
    void rootIssuesKeepTheOrderTheyWereAdded() {
        final GradingIssueCollector collector = new GradingIssueCollector();
        collector.root("profile", GradingRule.REQUIRED);
        collector.root("schema_version", GradingRule.REQUIRED);

        assertThat(fields(collector)).containsExactly("profile", "schema_version");
    }

    @Test
    void suitesAreOrderedByIndexThenByTheDocumentedFieldOrder() {
        final GradingIssueCollector collector = new GradingIssueCollector();
        collector.suite(1, "id", GradingRule.REQUIRED);
        collector.suite(0, "select.methods", GradingRule.INVALID_FORMAT);
        collector.suite(0, "points", GradingRule.NON_POSITIVE);
        collector.suite(0, "", GradingRule.INVALID_FORMAT);
        collector.suite(0, "select.classes", GradingRule.REQUIRED);
        collector.suite(0, "id", GradingRule.REQUIRED);

        assertThat(fields(collector)).containsExactly(
                "suites[0]", "suites[0].id", "suites[0].points", "suites[0].select.classes",
                "suites[0].select.methods", "suites[1].id");
    }

    @Test
    void anUnknownSuiteFieldSortsAfterTheKnownOnesOfItsSuite() {
        final GradingIssueCollector collector = new GradingIssueCollector();
        collector.suite(0, "surprise", GradingRule.UNKNOWN_KEY);
        collector.suite(0, "select.methods", GradingRule.INVALID_FORMAT);
        collector.suite(1, "id", GradingRule.REQUIRED);

        assertThat(fields(collector)).containsExactly("suites[0].select.methods", "suites[0].surprise", "suites[1].id");
    }

    @Test
    void onlyTheFirstIssueOfEachFieldAndRuleIsKept() {
        final GradingIssueCollector collector = new GradingIssueCollector();
        collector.suite(0, "points", GradingRule.NON_POSITIVE, Map.of("min", 1));
        collector.suite(0, "points", GradingRule.NON_POSITIVE, Map.of("min", 99));

        final List<GradingIssue> issues = collector.report().issues();

        assertThat(issues).hasSize(1);
        assertThat(issues.get(0).params()).containsEntry("min", 1);
    }

    @Test
    void theSameFieldWithAnotherRuleIsAnotherIssue() {
        final GradingIssueCollector collector = new GradingIssueCollector();
        collector.suite(0, "points", GradingRule.NON_POSITIVE);
        collector.suite(0, "points", GradingRule.INVALID_FORMAT);

        assertThat(collector.report().issues()).extracting(GradingIssue::rule)
                .containsExactly(GradingRule.NON_POSITIVE, GradingRule.INVALID_FORMAT);
    }

    @Test
    void theSameRuleOnDifferentSuitesIsNotDeduplicated() {
        final GradingIssueCollector collector = new GradingIssueCollector();
        collector.suite(0, "id", GradingRule.DUPLICATE_ID);
        collector.suite(1, "id", GradingRule.DUPLICATE_ID);

        assertThat(fields(collector)).containsExactly("suites[0].id", "suites[1].id");
    }
}
