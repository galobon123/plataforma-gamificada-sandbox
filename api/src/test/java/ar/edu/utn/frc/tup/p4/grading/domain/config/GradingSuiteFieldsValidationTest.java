package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Contract and boundary tests for suite fields (id, name, points and scoring)
 * validated by {@link GradingSuiteChecker} and {@link GradingConfigChecker}.
 */
@DisplayName("GradingSuiteFieldsValidationTest")
class GradingSuiteFieldsValidationTest {

    private static final String TEMPLATE = """
            schemaVersion: 1
            profile: java21-junit
            limits:
              timeoutSec: 60
              memoryMb: 512
            suites:
              - id: basicos
                name: "Casos basicos"
                points: 100
                select: { classes: ["ej.BasicTest"] }
                scoring: proportional
            """;

    private final GradingProfileLimitPolicy policy = GradingProfileFixtures.policy();

    @Nested
    @DisplayName("Suite id validation")
    class SuiteIdValidation {

        @ParameterizedTest(name = "blank or missing id: {0}")
        @ValueSource(strings = {"id: ''", "id: '   '", "id: null", "id: ~"})
        @DisplayName("Empty or null id reports REQUIRED")
        void emptyOrNullIdReportsRequired(final String idEntry) {
            final String yaml = TEMPLATE.replace("id: basicos", idEntry);
            final GradingCheckReport report = GradingConfigChecker.check(yaml, policy);
            assertThat(report.issues()).anySatisfy(issue -> {
                assertThat(issue.field()).isEqualTo("suites[0].id");
                assertThat(issue.rule()).isEqualTo(GradingRule.REQUIRED);
            });
        }

        @ParameterizedTest(name = "non-string id: {0}")
        @ValueSource(strings = {"id: 123", "id: true", "id: [basicos]", "id: {val: basicos}"})
        @DisplayName("Non-string id reports INVALID_FORMAT")
        void nonStringIdReportsInvalidFormat(final String idEntry) {
            final String yaml = TEMPLATE.replace("id: basicos", idEntry);
            final GradingCheckReport report = GradingConfigChecker.check(yaml, policy);
            assertThat(report.issues()).anySatisfy(issue -> {
                assertThat(issue.field()).isEqualTo("suites[0].id");
                assertThat(issue.rule()).isEqualTo(GradingRule.INVALID_FORMAT);
            });
        }
    }

    @Nested
    @DisplayName("Suite name validation")
    class SuiteNameValidation {

        @ParameterizedTest(name = "blank or null name: {0}")
        @ValueSource(strings = {"name: ''", "name: '   '", "name: null", "name: ~"})
        @DisplayName("Empty or null name reports REQUIRED")
        void emptyOrNullNameReportsRequired(final String nameEntry) {
            final String yaml = TEMPLATE.replace("name: \"Casos basicos\"", nameEntry);
            final GradingCheckReport report = GradingConfigChecker.check(yaml, policy);
            assertThat(report.issues()).anySatisfy(issue -> {
                assertThat(issue.field()).isEqualTo("suites[0].name");
                assertThat(issue.rule()).isEqualTo(GradingRule.REQUIRED);
            });
        }

        @ParameterizedTest(name = "non-string name: {0}")
        @ValueSource(strings = {"name: 123", "name: true", "name: [suite1]", "name: {val: name}"})
        @DisplayName("Non-string name reports INVALID_FORMAT")
        void nonStringNameReportsInvalidFormat(final String nameEntry) {
            final String yaml = TEMPLATE.replace("name: \"Casos basicos\"", nameEntry);
            final GradingCheckReport report = GradingConfigChecker.check(yaml, policy);
            assertThat(report.issues()).anySatisfy(issue -> {
                assertThat(issue.field()).isEqualTo("suites[0].name");
                assertThat(issue.rule()).isEqualTo(GradingRule.INVALID_FORMAT);
            });
        }
    }

    @Nested
    @DisplayName("Suite points validation")
    class SuitePointsValidation {

        @ParameterizedTest(name = "null points: {0}")
        @ValueSource(strings = {"points: null", "points: ~"})
        @DisplayName("Null points reports REQUIRED")
        void nullPointsReportsRequired(final String pointsEntry) {
            final String yaml = TEMPLATE.replace("points: 100", pointsEntry);
            final GradingCheckReport report = GradingConfigChecker.check(yaml, policy);
            assertThat(report.issues()).anySatisfy(issue -> {
                assertThat(issue.field()).isEqualTo("suites[0].points");
                assertThat(issue.rule()).isEqualTo(GradingRule.REQUIRED);
            });
        }

    }

    @Nested
    @DisplayName("Suite scoring strategy validation")
    class SuiteScoringValidation {

        @Test
        @DisplayName("Missing scoring reports REQUIRED")
        void missingScoringReportsRequired() {
            final String yaml = TEMPLATE.replace("scoring: proportional\n", "");
            final GradingCheckReport report = GradingConfigChecker.check(yaml, policy);
            assertThat(report.issues()).anySatisfy(issue -> {
                assertThat(issue.field()).isEqualTo("suites[0].scoring");
                assertThat(issue.rule()).isEqualTo(GradingRule.REQUIRED);
            });
        }
    }
}
