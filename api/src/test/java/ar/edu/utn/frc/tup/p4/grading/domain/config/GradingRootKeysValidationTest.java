package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit and contract tests for unknown root keys, a duplicated root key
 * and a missing required root field using {@link GradingConfigChecker} and {@link GradingYamlParser}.
 */
@DisplayName("GradingRootKeysValidationTest")
class GradingRootKeysValidationTest {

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
    private final GradingYamlParser parser = new GradingYamlParser(policy);

    @Nested
    @DisplayName("Unknown root keys validation")
    class UnknownRootKeysValidation {

        @Test
        @DisplayName("Multiple unknown root keys are all collected in issue report")
        void multipleUnknownRootKeysCollected() {
            final String yaml = TEMPLATE + "author: Jane Doe\nrevision: 4\n";
            final GradingCheckReport report = GradingConfigChecker.check(yaml, policy);
            final List<String> unknownFields = report.issues().stream()
                    .filter(i -> i.rule() == GradingRule.UNKNOWN_KEY)
                    .map(GradingIssue::field)
                    .toList();
            assertThat(unknownFields).contains("author", "revision");
        }
    }

    @Nested
    @DisplayName("Duplicate root keys rejected by parser")
    class DuplicateRootKeysValidation {

        @Test
        @DisplayName("Duplicate schemaVersion throws parse error")
        void duplicateSchemaVersionThrows() {
            final String yaml = "schemaVersion: 1\n" + TEMPLATE;
            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageStartingWith("Invalid grading YAML syntax");
        }
    }

    @Nested
    @DisplayName("Missing required root keys validation")
    class MissingRequiredRootKeysValidation {

        @Test
        @DisplayName("Missing suites reports REQUIRED on suites")
        void missingSuitesReportsRequired() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    limits:
                      timeoutSec: 60
                      memoryMb: 512
                    """;
            final GradingCheckReport report = GradingConfigChecker.check(yaml, policy);
            assertThat(report.issues()).anySatisfy(issue -> {
                assertThat(issue.field()).isEqualTo("suites");
                assertThat(issue.rule()).isEqualTo(GradingRule.REQUIRED);
            });
        }
    }
}
