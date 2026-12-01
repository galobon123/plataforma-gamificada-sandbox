package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * HU-12.3-T3: one {@code grading.yml} describes one tests evaluation. Analysis tool options are
 * not part of the format, so a file that mixes them in is rejected on the key, by the parser the
 * dispatch runs and by the checker the validate route answers with.
 */
class AnalysisKeysRejectionTest {

    private static final String TESTS_ONLY = """
            schemaVersion: 1
            profile: java21-junit
            suites:
              - id: basicos
                name: "Casos basicos"
                points: 100
                select: { classes: ["ej4.BasicTest"] }
                scoring: proportional
            """;

    private final GradingProfileLimitPolicy policy = GradingProfileFixtures.policy();

    private final GradingYamlParser parser = new GradingYamlParser(policy);

    @Test
    @DisplayName("a tests-only grading.yml is valid, with or without the deprecated image")
    void aTestsOnlyFileIsValid() {
        final String withImage = TESTS_ONLY.replace("profile: java21-junit",
                "profile: java21-junit\nimage: runner-java21-junit@sha256:" + "a".repeat(64));

        assertThat(parser.parse(TESTS_ONLY).getProfile()).isEqualTo("java21-junit");
        assertThat(parser.parse(withImage).getProfile()).isEqualTo("java21-junit");
        assertThat(GradingConfigChecker.check(TESTS_ONLY, policy).issues()).isEmpty();
        assertThat(GradingConfigChecker.check(withImage, policy).issues()).isEmpty();
    }

    @ParameterizedTest(name = "root key {0}")
    @ValueSource(strings = {"tool", "analysis", "pmd", "rules", "ruleset", "tools"})
    @DisplayName("an analysis option at the root is an unknown key on that field")
    void anAnalysisOptionAtTheRootIsRejected(final String key) {
        final String yaml = TESTS_ONLY + key + ": GodClass\n";

        assertThatThrownBy(() -> parser.parse(yaml))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getField()).isEqualTo(key);
                    assertThat(ex.getSuiteId()).isNull();
                    assertThat(ex.getMessage()).contains("unknown key").contains(key);
                });
        assertThat(GradingConfigChecker.check(yaml, policy).issues())
                .extracting(GradingIssue::field, GradingIssue::rule)
                .containsExactly(tuple(key, GradingRule.UNKNOWN_KEY));
    }

    @Test
    @DisplayName("a nested analysis block next to the tests is rejected on its root key")
    void aNestedAnalysisBlockIsRejected() {
        final String yaml = TESTS_ONLY + """
                analysis:
                  tool: pmd
                  rules: [GodClass]
                """;

        assertThatThrownBy(() -> parser.parse(yaml))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class,
                        ex -> assertThat(ex.getField()).isEqualTo("analysis"));
        assertThat(GradingConfigChecker.check(yaml, policy).issues())
                .extracting(GradingIssue::field, GradingIssue::rule)
                .containsExactly(tuple("analysis", GradingRule.UNKNOWN_KEY));
    }

    @ParameterizedTest(name = "suite key {0}")
    @ValueSource(strings = {"tool", "ruleset", "rules"})
    @DisplayName("an analysis option inside a suite is an unknown key of that suite")
    void anAnalysisOptionInsideASuiteIsRejected(final String key) {
        final String yaml = TESTS_ONLY.replace("scoring: proportional",
                "scoring: proportional\n    " + key + ": pmd");

        assertThatThrownBy(() -> parser.parse(yaml))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getField()).isEqualTo(key);
                    assertThat(ex.getSuiteId()).isEqualTo("basicos");
                    assertThat(ex.getMessage()).contains("unknown key").contains(key);
                });
        assertThat(GradingConfigChecker.check(yaml, policy).issues())
                .extracting(GradingIssue::field, GradingIssue::rule)
                .containsExactly(tuple("suites[0]." + key, GradingRule.UNKNOWN_KEY));
    }
}
