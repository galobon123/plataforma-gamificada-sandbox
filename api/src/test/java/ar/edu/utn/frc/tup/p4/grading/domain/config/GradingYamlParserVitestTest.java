package ar.edu.utn.frc.tup.p4.grading.domain.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A grading.yml of the node22-vitest profile selects test files and describe > it names. */
class GradingYamlParserVitestTest {

    private static final String VITEST = """
            schemaVersion: 1
            profile: node22-vitest
            limits: { timeoutSec: 30, memoryMb: 512 }
            suites:
              - id: basics
                name: "Basics"
                points: 40
                select: { classes: ["generated.test.js"] }
                scoring: proportional
              - id: edges
                name: "Edges"
                points: 60
                select: { classes: ["other.test.js"], methods: ["math > adds", "math > nested > subtracts"] }
                scoring: all_or_nothing
            """;

    private static final String JAVA = """
            schemaVersion: 1
            profile: java21-junit
            suites:
              - id: basicos
                name: "Basicos"
                points: 100
                select: { classes: ["ej4.BasicTest"], methods: ["suma"] }
                scoring: proportional
            """;

    private final GradingProfileLimitPolicy policy = GradingProfileFixtures.policy(
            GradingProfileFixtures.catalog(GradingProfileFixtures.JAVA21_DEFAULT,
                    GradingProfileFixtures.NODE22_VITEST));
    private final GradingYamlParser parser = new GradingYamlParser(policy);

    @Test
    @DisplayName("parses test files and describe > it names for the Vitest profile")
    void parsesAVitestSpec() {
        final GradingConfig config = parser.parse(VITEST);

        assertThat(config.getProfile()).isEqualTo("node22-vitest");
        assertThat(config.getSuites().get(0).getSelect().getClasses()).containsExactly("generated.test.js");
        assertThat(config.getSuites().get(1).getSelect().getMethods())
                .containsExactly("math > adds", "math > nested > subtracts");
    }

    @Test
    @DisplayName("the Java profile still parses what it parsed")
    void javaStillParses() {
        assertThat(parser.parse(JAVA).getSuites()).hasSize(1);
    }

    @Test
    @DisplayName("a Java class name is refused under the Vitest profile")
    void vitestRefusesJavaNames() {
        final String yaml = VITEST.replace("generated.test.js", "ej4.BasicTest");

        assertThatThrownBy(() -> parser.parse(yaml))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageContaining("is not a valid Vitest test file");
    }

    @Test
    @DisplayName("a test file is refused under the Java profile")
    void javaRefusesTestFiles() {
        final String yaml = JAVA.replace("ej4.BasicTest", "generated.test.js/x");

        assertThatThrownBy(() -> parser.parse(yaml))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageContaining("is not a valid Java binary name");
    }

    @Test
    @DisplayName("a describe > it name is refused under the Java profile")
    void javaRefusesDescribeIt() {
        final String yaml = JAVA.replace("\"suma\"", "\"math > adds\"");

        assertThatThrownBy(() -> parser.parse(yaml))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageContaining("is not a valid Java identifier");
    }

    @Test
    @DisplayName("a stored grading.yml is read again without the catalog and accepts either syntax")
    void storedAcceptsEither() {
        assertThat(parser.parseStored(VITEST).getSuites()).hasSize(2);
        assertThat(parser.parseStored(JAVA).getSuites()).hasSize(1);
    }

    @Test
    @DisplayName("the overlap check works on test files and names")
    void overlapIsStillChecked() {
        final String yaml = VITEST.replace("other.test.js", "generated.test.js")
                .replace(", methods: [\"math > adds\", \"math > nested > subtracts\"]", "");

        assertThatThrownBy(() -> parser.parse(yaml)).isInstanceOf(GradingParseException.class);
    }

    @Test
    @DisplayName("the checker that lists every error knows the syntax of the profile")
    void theCheckerKnowsTheProfile() {
        assertThat(GradingConfigChecker.check(VITEST, policy).issues()).isEmpty();
        assertThat(GradingConfigChecker.check(JAVA, policy).issues()).isEmpty();

        final GradingCheckReport wrong = GradingConfigChecker.check(
                VITEST.replace("generated.test.js", "ej4.BasicTest"), policy);

        assertThat(wrong.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.rule()).isEqualTo(GradingRule.INVALID_FORMAT);
            assertThat(issue.field()).isEqualTo("suites[0].select.classes");
        });
    }

    @Test
    @DisplayName("the validator and the checker agree on the Vitest draft")
    void validatorAndCheckerAgree() {
        final String broken = VITEST.replace("math > adds", "math > ");

        assertThatThrownBy(() -> parser.parse(broken)).isInstanceOf(GradingParseException.class);
        assertThat(GradingConfigChecker.check(broken, policy).issues()).isNotEmpty();
    }

    @Test
    @DisplayName("a composition grading.yml under the Java profile parses mixed Java and Vitest suites")
    void mixedCompositionParsesUnderJavaProfile() {
        final String mixed = """
                schemaVersion: 1
                profile: java21-junit
                suites:
                  - id: java-suite
                    name: "Java suite"
                    points: 50
                    select: { classes: ["ej4.BasicTest"] }
                    scoring: proportional
                  - id: vitest-suite
                    name: "Vitest suite"
                    points: 50
                    select: { classes: ["math.test.js"], methods: ["math > adds"] }
                    scoring: proportional
                suite_to_component:
                  java-suite: api-a
                  vitest-suite: web-ui
                """;

        final GradingConfig config = parser.parse(mixed);

        assertThat(config.getSuites()).hasSize(2);
        assertThat(config.getSuites().get(0).getSelect().getClasses()).containsExactly("ej4.BasicTest");
        assertThat(config.getSuites().get(1).getSelect().getClasses()).containsExactly("math.test.js");
        assertThat(config.getSuites().get(1).getSelect().getMethods()).containsExactly("math > adds");
    }

    @Test
    @DisplayName("a non-composition grading.yml under the Java profile still rejects Vitest selectors")
    void nonCompositionUnderJavaProfileStillRejectsVitestSelectors() {
        final String nonComp = """
                schemaVersion: 1
                profile: java21-junit
                suites:
                  - id: vitest-suite
                    name: "Vitest suite"
                    points: 100
                    select: { classes: ["tests/math.test.js"] }
                    scoring: proportional
                """;

        assertThatThrownBy(() -> parser.parse(nonComp))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageContaining("is not a valid Java binary name");
    }

    @Test
    @DisplayName("the checker accepts mixed composition suites without reporting invalid format")
    void checkerAcceptsMixedComposition() {
        final String mixed = """
                schemaVersion: 1
                profile: java21-junit
                suites:
                  - id: java-suite
                    name: "Java suite"
                    points: 50
                    select: { classes: ["ej4.BasicTest"] }
                    scoring: proportional
                  - id: vitest-suite
                    name: "Vitest suite"
                    points: 50
                    select: { classes: ["math.test.js"] }
                    scoring: proportional
                suite_to_component:
                  java-suite: api-a
                  vitest-suite: web-ui
                """;

        assertThat(GradingConfigChecker.check(mixed, policy).issues()).isEmpty();
    }
}
