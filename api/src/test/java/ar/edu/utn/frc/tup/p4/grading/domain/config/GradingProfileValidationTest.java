package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Boundary tests for {@code profile} in {@link GradingYamlParser} and {@link GradingConfigChecker}.
 */
class GradingProfileValidationTest {

    private static final String TEMPLATE = """
            schemaVersion: 1
            profile: %s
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

    private final GradingProfileLimitPolicy policy = GradingProfileFixtures.policy(
            GradingProfileFixtures.catalog(GradingProfileFixtures.JAVA21_DEFAULT, GradingProfileFixtures.NODE22_VITEST));

    static Stream<Arguments> rejectedProfiles() {
        return Stream.of(
                Arguments.of("wrong case", "Java21-Junit", GradingRule.UNSUPPORTED_PROFILE),
                Arguments.of("blank", "\"   \"", GradingRule.REQUIRED),
                Arguments.of("number", "21", GradingRule.INVALID_FORMAT));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedProfiles")
    @DisplayName("a profile that is not a known string is rejected on its field with the matching rule")
    void rejectsTheProfileWithItsRule(final String name, final String profile, final GradingRule rule) {
        assertThat(GradingConfigChecker.check(TEMPLATE.formatted(profile), policy).issues())
                .containsExactly(new GradingIssue("profile", rule, Map.of()));
    }

    @Test
    @DisplayName("profile with leading and trailing whitespaces is trimmed")
    void profileTrimmed() {
        final String yaml = TEMPLATE.formatted("\"  java21-junit  \"");

        assertThat(new GradingYamlParser(policy).parse(yaml).getProfile()).isEqualTo("java21-junit");
        assertThat(GradingConfigChecker.check(yaml, policy).issues()).isEmpty();
    }
}
