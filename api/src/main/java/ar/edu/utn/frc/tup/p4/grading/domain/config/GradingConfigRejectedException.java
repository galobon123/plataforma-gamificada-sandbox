package ar.edu.utn.frc.tup.p4.grading.domain.config;

import java.util.List;

/**
 * A draft rejected by the validator, with every error the checker found.
 */
// HU-8.3-T3: it keeps the suite, field and message of the validator's
// exception, so callers that catch GradingParseException see no change.
public final class GradingConfigRejectedException extends InvalidGradingConfigurationException {

    /** Serialization version identifier. */
    private static final long serialVersionUID = 1L;

    /** What the checker found. */
    private final transient GradingCheckReport report;

    /**
     * @param checkReport what the checker found
     * @param cause the exception of the validator
     */
    public GradingConfigRejectedException(final GradingCheckReport checkReport, final GradingParseException cause) {
        super(cause.getSuiteId(), cause.getField(), cause.getMessage(), cause);
        this.report = checkReport;
    }

    /**
     * @return what the checker found
     */
    public GradingCheckReport getReport() {
        return report;
    }

    /**
     * @return every issue found, in report order
     */
    public List<GradingIssue> getIssues() {
        return report.issues();
    }
}
