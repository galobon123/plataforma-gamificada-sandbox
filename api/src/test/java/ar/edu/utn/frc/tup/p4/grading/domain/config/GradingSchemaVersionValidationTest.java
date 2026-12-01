package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Boundary test for the type of {@code schemaVersion} in {@link GradingConfigChecker}.
 */
class GradingSchemaVersionValidationTest {

    private static final String TEMPLATE = """
            schemaVersion: "1"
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

    @Test
    @DisplayName("a schemaVersion that is not an integer is rejected with INVALID_FORMAT")
    void nonIntegerVersionRejected() {
        assertThat(GradingConfigChecker.check(TEMPLATE, GradingProfileFixtures.policy()).issues())
                .containsExactly(new GradingIssue("schemaVersion", GradingRule.INVALID_FORMAT, Map.of()));
    }
}
