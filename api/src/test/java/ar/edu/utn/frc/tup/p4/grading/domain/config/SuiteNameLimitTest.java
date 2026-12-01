package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The 100-character cap of a suite name (#784): it applies to a new config and to the draft check,
 * never to a grading.yml that was already stored.
 */
class SuiteNameLimitTest {

    private static final int MAX = GradingSuite.MAX_NAME_LENGTH;

    private final GradingYamlParser parser = new GradingYamlParser(GradingProfileFixtures.policy());

    @Test
    @DisplayName("validateAndParse accepts a name of exactly 100 characters")
    void newConfigAcceptsTheLimit() {
        assertThatCode(() -> parser.validateAndParse(yaml("n".repeat(MAX)))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("validateAndParse rejects a name of 101 characters on 'name'")
    void newConfigRejectsOverTheLimit() {
        assertThatThrownBy(() -> parser.validateAndParse(yaml("n".repeat(MAX + 1))))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getSuiteId()).isEqualTo("a");
                    assertThat(ex.getField()).isEqualTo("name");
                });
    }

    @Test
    @DisplayName("parseStored still reads a stored config whose name is over the limit")
    void storedConfigIsNotCapped() {
        final GradingConfig config = parser.parseStored(yaml("n".repeat(MAX * 5)));

        assertThat(config.getSuites().get(0).getName()).hasSize(MAX * 5);
    }

    @Test
    @DisplayName("The error message does not echo a huge name")
    void errorMessageIsBounded() {
        final String huge = "n".repeat(5_000);

        assertThatThrownBy(() -> parser.validateAndParse(yaml(huge, "wrong")))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> assertThat(ex.getMessage()).hasSizeLessThan(1_000).doesNotContain(huge));
    }

    @Test
    @DisplayName("The domain validate bounds the name in its message too")
    void domainMessageIsBounded() {
        final String huge = "n".repeat(5_000);
        final GradingSuite suite = new GradingSuite("a", huge, 100,
                new GradingSelect(List.of("p.A")), ScoringMode.PROPORTIONAL);

        assertThatThrownBy(() -> suite.validate(0))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> assertThat(ex.getMessage()).hasSizeLessThan(1_000).doesNotContain(huge));
    }

    @Test
    @DisplayName("The cap counts code points: 100 emoji are valid, 101 are not")
    void capCountsCodePoints() {
        final String hundred = "😀".repeat(MAX);

        assertThatCode(() -> parser.validateAndParse(yaml(hundred))).doesNotThrowAnyException();
        assertThatThrownBy(() -> parser.validateAndParse(yaml(hundred + "😀")))
                .isInstanceOf(InvalidGradingConfigurationException.class);
        assertThat(GradingConfigChecker.check(yaml(hundred), GradingProfileFixtures.policy()).issues()).isEmpty();
    }

    private static String yaml(final String name) {
        return yaml(name, "p.A");
    }

    private static String yaml(final String name, final String points) {
        return "schemaVersion: 1\nprofile: java21-junit\nsuites:\n  - id: a\n    name: \"" + name
                + "\"\n    points: " + ("wrong".equals(points) ? "-1" : "100")
                + "\n    select: { classes: [p.A] }\n    scoring: proportional\n";
    }
}
