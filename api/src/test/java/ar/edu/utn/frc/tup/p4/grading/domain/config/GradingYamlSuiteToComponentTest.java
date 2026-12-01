package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The optional {@code suite_to_component} root key of grading.yml correlates every suite with the composition
 * component it evaluates. It carries no points; a grading.yml without it is the unchanged v1 file.
 */
class GradingYamlSuiteToComponentTest {

    private static final String SUITES = """
            schemaVersion: 1
            profile: java21-junit
            suites:
              - id: a-basic
                name: A
                points: 60
                select: { classes: ["ej4.ABasic"] }
                scoring: proportional
              - id: ui-smoke
                name: UI
                points: 40
                select: { classes: ["ej4.UiSmoke"] }
                scoring: proportional
            """;

    private final GradingConfigParser parser = GradingProfileFixtures.parser();

    @Test
    @DisplayName("a grading.yml without suite_to_component has an empty map and is the v1 file")
    void absentMapIsEmpty() {
        assertThat(parser.validateAndParse(SUITES).getSuiteToComponent()).isEmpty();
    }

    @Test
    @DisplayName("suite_to_component is read in suite order, from a new file and from the stored JSON")
    void mapIsParsed() {
        final String yml = SUITES + "suite_to_component:\n  ui-smoke: web-ui\n  a-basic: api-a\n";

        final GradingConfig parsed = parser.validateAndParse(yml);
        final GradingConfig stored = parser.parseStored("{\"schemaVersion\":1,\"profile\":\"java21-junit\","
                + "\"suites\":[{\"id\":\"a-basic\",\"name\":\"A\",\"points\":60,"
                + "\"select\":{\"classes\":[\"ej4.ABasic\"]},\"scoring\":\"proportional\"}],"
                + "\"suite_to_component\":{\"a-basic\":\"api-a\"}}");

        assertThat(parsed.getSuiteToComponent()).containsExactly(
                java.util.Map.entry("a-basic", "api-a"), java.util.Map.entry("ui-smoke", "web-ui"));
        assertThat(stored.getSuiteToComponent()).containsExactly(java.util.Map.entry("a-basic", "api-a"));
    }

    @Test
    @DisplayName("suite_to_component that is not a mapping is refused on its field")
    void notAMappingIsRefused() {
        assertRefused(SUITES + "suite_to_component: [api-a]\n", "suite_to_component");
    }

    @Test
    @DisplayName("a suite missing from suite_to_component is refused: every suite belongs to one component")
    void untaggedSuiteIsRefused() {
        assertRefused(SUITES + "suite_to_component:\n  a-basic: api-a\n", "suite_to_component");
    }

    @Test
    @DisplayName("a key that is not a suite of the file is refused")
    void unknownSuiteIsRefused() {
        assertRefused(SUITES + "suite_to_component:\n  a-basic: api-a\n  ui-smoke: web-ui\n  ghost: api-a\n",
                "suite_to_component.ghost");
    }

    @Test
    @DisplayName("a component id outside the Practical format is refused")
    void badComponentIdIsRefused() {
        assertRefused(SUITES + "suite_to_component:\n  a-basic: API_A\n  ui-smoke: web-ui\n",
                "suite_to_component.a-basic");
    }

    private void assertRefused(final String yml, final String field) {
        assertThatThrownBy(() -> parser.validateAndParse(yml))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class,
                        ex -> assertThat(ex.getField()).isEqualTo(field));
    }
}
