package ar.edu.utn.frc.tup.p4.grading.domain.config;

import java.util.List;
import java.util.Objects;

/**
 * @param issues every error found, in report order, one per field and rule
 */
// HU-8.3-T3: what the checker found in a rejected draft.
@SuppressWarnings("PMD.UnusedAssignment")
public record GradingCheckReport(List<GradingIssue> issues) {

    /** Most issues a response lists; the count still covers all of them. */
    public static final int MAX_REPORTED_ISSUES = 50;

    /** Keeps an immutable copy of the issues. */
    public GradingCheckReport {
        issues = issues == null ? List.of() : List.copyOf(issues.stream().filter(Objects::nonNull).toList());
    }

    /**
     * @return the first {@link #MAX_REPORTED_ISSUES} issues
     */
    public List<GradingIssue> firstIssues() {
        return issues.subList(0, Math.min(issues.size(), MAX_REPORTED_ISSUES));
    }

    /**
     * @return how many issues were found, listed or not
     */
    public int errorCount() {
        return issues.size();
    }
}
