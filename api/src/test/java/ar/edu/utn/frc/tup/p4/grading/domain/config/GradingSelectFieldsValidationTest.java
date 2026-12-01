package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Contract and boundary tests for suite selection rules (classes and methods)
 * checked by {@link GradingSelectChecker} and {@link GradingConfigChecker}.
 */
@DisplayName("GradingSelectFieldsValidationTest")
class GradingSelectFieldsValidationTest {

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
                select:
                  classes: ["ej.BasicTest"]
                scoring: proportional
            """;

    private final GradingProfileLimitPolicy policy = GradingProfileFixtures.policy(
            GradingProfileFixtures.catalog(
                    GradingProfileFixtures.JAVA21_DEFAULT,
                    GradingProfileFixtures.NODE22_VITEST));

    @Nested
    @DisplayName("Select classes validation")
    class SelectClassesValidation {

        @Test
        @DisplayName("Missing classes key is rejected with REQUIRED")
        void missingClassesKeyRejected() {
            final String yaml = TEMPLATE.replace("      classes: [\"ej.BasicTest\"]\n",
                    "      methods: [\"run\"]\n");
            final GradingCheckReport report = GradingConfigChecker.check(yaml, policy);
            assertThat(report.issues()).anySatisfy(issue -> {
                assertThat(issue.field()).isEqualTo("suites[0].select.classes");
                assertThat(issue.rule()).isEqualTo(GradingRule.REQUIRED);
            });
        }

        @ParameterizedTest(name = "non-list classes: {0}")
        @ValueSource(strings = {"classes: 'ej.BasicTest'", "classes: 123", "classes: true", "classes: {name: test}"})
        @DisplayName("Non-list classes property is rejected with INVALID_FORMAT")
        void nonListClassesRejected(final String classesEntry) {
            final String yaml = TEMPLATE.replace("classes: [\"ej.BasicTest\"]", classesEntry);
            final GradingCheckReport report = GradingConfigChecker.check(yaml, policy);
            assertThat(report.issues()).anySatisfy(issue -> {
                assertThat(issue.field()).isEqualTo("suites[0].select.classes");
                assertThat(issue.rule()).isEqualTo(GradingRule.INVALID_FORMAT);
            });
        }

    }

    @Nested
    @DisplayName("Select methods validation")
    class SelectMethodsValidation {

        @Test
        @DisplayName("Empty methods list is tolerated")
        void emptyMethodsListTolerated() {
            final String yaml = TEMPLATE.replace("classes: [\"ej.BasicTest\"]",
                    "classes: [\"ej.BasicTest\"]\n      methods: []");
            final GradingCheckReport report = GradingConfigChecker.check(yaml, policy);
            assertThat(report.issues()).noneMatch(i -> i.field().contains("methods"));
        }

        @ParameterizedTest(name = "non-list methods: {0}")
        @ValueSource(strings = {"methods: 'singleMethod'", "methods: 123", "methods: true"})
        @DisplayName("Non-list methods property reports INVALID_FORMAT")
        void nonListMethodsReported(final String methodsEntry) {
            final String yaml = TEMPLATE.replace("classes: [\"ej.BasicTest\"]",
                    "classes: [\"ej.BasicTest\"]\n      " + methodsEntry);
            final GradingCheckReport report = GradingConfigChecker.check(yaml, policy);
            assertThat(report.issues()).anySatisfy(issue -> {
                assertThat(issue.field()).isEqualTo("suites[0].select.methods");
                assertThat(issue.rule()).isEqualTo(GradingRule.INVALID_FORMAT);
            });
        }

    }
}
