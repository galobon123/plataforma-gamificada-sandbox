package ar.edu.utn.frc.tup.p4.grading.domain.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GradingCheckReportTest {

    @Test
    void nullIssuesCollectionDefaultsToEmpty() {
        final GradingCheckReport report = new GradingCheckReport(null);
        assertThat(report.issues()).isEmpty();
        assertThat(report.errorCount()).isZero();
        assertThat(report.firstIssues()).isEmpty();
    }

    @Test
    void filtersOutNullElementsFromIssuesList() {
        final List<GradingIssue> issuesWithNulls = new ArrayList<>();
        issuesWithNulls.add(new GradingIssue("f1", GradingRule.REQUIRED, Map.of()));
        issuesWithNulls.add(null);

        final GradingCheckReport report = new GradingCheckReport(issuesWithNulls);
        assertThat(report.errorCount()).isEqualTo(1);
        assertThat(report.issues()).hasSize(1);
    }

    @Test
    void gradingIssueHandlesNullAndNullValuedParams() {
        assertThatCode(() -> {
            final GradingIssue issueNullParams = new GradingIssue("f", GradingRule.REQUIRED, null);
            assertThat(issueNullParams.params()).isEmpty();

            final Map<String, Object> mapWithNulls = new HashMap<>();
            mapWithNulls.put("validKey", 123);
            mapWithNulls.put("nullKey", null);
            mapWithNulls.put(null, "nullValue");

            final GradingIssue issueWithNulls = new GradingIssue("f", GradingRule.REQUIRED, mapWithNulls);
            assertThat(issueWithNulls.params()).containsEntry("validKey", 123);
            assertThat(issueWithNulls.params()).doesNotContainKey("nullKey");
        }).doesNotThrowAnyException();
    }
}
