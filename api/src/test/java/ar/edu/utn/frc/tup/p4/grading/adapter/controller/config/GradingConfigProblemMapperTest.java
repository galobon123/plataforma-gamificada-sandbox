package ar.edu.utn.frc.tup.p4.grading.adapter.controller.config;

import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingCheckReport;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigRejectedException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingIssue;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingRule;
import ar.edu.utn.frc.tup.p4.grading.domain.config.InvalidGradingConfigurationException;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.FieldErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.FieldViolation;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

class GradingConfigProblemMapperTest {

    @Test
    void mapsEachKindOfRuleToItsGenericCodeAndAddsTheRule() {
        final ApiException problem = GradingConfigProblemMapper.toApiException(rejection(List.of(
                new GradingIssue("schemaVersion", GradingRule.REQUIRED, Map.of()),
                new GradingIssue("suites[0].id", GradingRule.TOO_LONG, Map.of("max", 64)),
                new GradingIssue("grading_config", GradingRule.YAML_SYNTAX, Map.of()),
                new GradingIssue("suites", GradingRule.NON_POSITIVE, Map.of("min", 1)))));

        assertThat(problem.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(problem.getMessage()).isEqualTo(GradingConfigProblemMapper.DETAIL);
        assertThat(problem.getParams()).isEqualTo(Map.of("errorCount", 4));
        assertThat(problem.getFieldErrors()).containsExactly(
                new FieldViolation("schemaVersion", FieldErrorCode.VALIDATION_REQUIRED, Map.of("rule", "REQUIRED")),
                new FieldViolation("suites[0].id", FieldErrorCode.VALIDATION_TOO_LONG,
                        Map.of("rule", "TOO_LONG", "max", 64)),
                new FieldViolation("grading_config", FieldErrorCode.VALIDATION_INVALID_FORMAT,
                        Map.of("rule", "YAML_SYNTAX")),
                new FieldViolation("suites", FieldErrorCode.VALIDATION_INVALID_VALUE,
                        Map.of("rule", "NON_POSITIVE", "min", 1)));
    }

    @Test
    void keepsTheRejectionAsTheCause() {
        final GradingConfigRejectedException rejection = rejection(List.of(
                new GradingIssue("suites", GradingRule.UNSPECIFIED, Map.of())));

        assertThat(GradingConfigProblemMapper.toApiException(rejection).getCause()).isSameAs(rejection);
    }

    private static GradingConfigRejectedException rejection(final List<GradingIssue> issues) {
        return new GradingConfigRejectedException(new GradingCheckReport(issues),
                new InvalidGradingConfigurationException(null, "suites", "invalid points sum"));
    }
}
