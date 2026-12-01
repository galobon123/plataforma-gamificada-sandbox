package ar.edu.utn.frc.tup.p4.grading.adapter.controller.config;

import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingCheckReport;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigRejectedException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingIssue;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingRule;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.FieldErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.FieldViolation;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * Turns a rejected draft into the 422 of the validate endpoint (HU-8.3-T3).
 */
// The detail is fixed and carries no value of the draft; the form reads the
// errors, each with its field and params.rule, and translates by the rule.
final class GradingConfigProblemMapper {

    /** Detail of every rejection. */
    static final String DETAIL = "The grading configuration has errors.";

    private GradingConfigProblemMapper() {
        // Utility class.
    }

    /**
     * @param ex the rejected draft
     * @return the 422 with the first issues and the count of all of them
     */
    static ApiException toApiException(final GradingConfigRejectedException ex) {
        final GradingCheckReport report = ex.getReport();
        final List<FieldViolation> violations = report.firstIssues().stream()
                .map(GradingConfigProblemMapper::toViolation)
                .toList();
        final ApiException problem = new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                ErrorCode.SANDBOX_INVALID_GRADING_CONFIG, DETAIL, Map.of("errorCount", report.errorCount()), violations);
        // The cause helps diagnosis on the server; it never reaches the body.
        problem.initCause(ex);
        return problem;
    }

    private static FieldViolation toViolation(final GradingIssue issue) {
        final Map<String, Object> params = new HashMap<>(issue.params());
        params.put("rule", issue.rule().name());
        return new FieldViolation(issue.field(), codeOf(issue.rule()), params);
    }

    private static FieldErrorCode codeOf(final GradingRule rule) {
        return switch (rule.getKind()) {
            case REQUIRED -> FieldErrorCode.VALIDATION_REQUIRED;
            case TOO_LONG -> FieldErrorCode.VALIDATION_TOO_LONG;
            case INVALID_FORMAT -> FieldErrorCode.VALIDATION_INVALID_FORMAT;
            case INVALID_VALUE -> FieldErrorCode.VALIDATION_INVALID_VALUE;
        };
    }
}
