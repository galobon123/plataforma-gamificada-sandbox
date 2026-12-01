package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GradingYamlParserTest {

    private GradingYamlParser parser;

    @BeforeEach
    void setUp() {
        parser = new GradingYamlParser(GradingProfileFixtures.policy());
    }

    @Nested
    @DisplayName("Valid Schema v1 parsing")
    class ValidParsingTests {

        @Test
        @DisplayName("Parses canonical v1 grading.yml specification successfully")
        void parsesCanonicalV1Spec() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa
                    limits: { timeoutSec: 120, memoryMb: 1024 }
                    suites:
                      - id: basicos
                        name: "Casos básicos"
                        points: 40
                        select: { classes: ["ej4.BasicTest"] }
                        scoring: proportional
                      - id: bordes
                        name: "Casos borde"
                        points: 60
                        select: { classes: ["ej4.EdgeTest"], methods: ["nullInput", "emptyList"] }
                        scoring: all_or_nothing
                    """;

            final GradingConfig config = parser.parse(yaml);

            assertThat(config).isNotNull();
            assertThat(config.getSchemaVersion()).isEqualTo(1);
            assertThat(config.getProfile()).isEqualTo("java21-junit");
            assertThat(config.getImage()).isEqualTo("runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa");

            assertThat(config.getLimits()).isNotNull();
            assertThat(config.getLimits().getTimeoutSec()).isEqualTo(120);
            assertThat(config.getLimits().getMemoryMb()).isEqualTo(1024);

            final List<GradingSuite> suites = config.getSuites();
            assertThat(suites).hasSize(2);

            final GradingSuite suite1 = suites.get(0);
            assertThat(suite1.getId()).isEqualTo("basicos");
            assertThat(suite1.getName()).isEqualTo("Casos básicos");
            assertThat(suite1.getPoints()).isEqualByComparingTo(BigDecimal.valueOf(40));
            assertThat(suite1.getScoring()).isEqualTo(ScoringMode.PROPORTIONAL);
            assertThat(suite1.getSelect().getClasses()).containsExactly("ej4.BasicTest");
            assertThat(suite1.getSelect().getMethods()).isNull();

            final GradingSuite suite2 = suites.get(1);
            assertThat(suite2.getId()).isEqualTo("bordes");
            assertThat(suite2.getName()).isEqualTo("Casos borde");
            assertThat(suite2.getPoints()).isEqualByComparingTo(BigDecimal.valueOf(60));
            assertThat(suite2.getScoring()).isEqualTo(ScoringMode.ALL_OR_NOTHING);
            assertThat(suite2.getSelect().getClasses()).containsExactly("ej4.EdgeTest");
            assertThat(suite2.getSelect().getMethods()).containsExactly("nullInput", "emptyList");
        }

        @Test
        @DisplayName("Parses YAML with disjoint methods of the same class in different suites")
        void parsesDisjointMethodsOfSameClass() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner-java21-junit:latest
                    suites:
                      - id: suite-nulls
                        name: "Casos Null"
                        points: 30
                        select:
                          classes: ["ej4.EdgeTest"]
                          methods: ["nullInput"]
                        scoring: proportional
                      - id: suite-empties
                        name: "Casos Vacíos"
                        points: 70
                        select:
                          classes: ["ej4.EdgeTest"]
                          methods: ["emptyList", "emptyMap"]
                        scoring: all_or_nothing
                    """;

            final GradingConfig config = parser.parse(yaml);
            assertThat(config).isNotNull();
            assertThat(config.getSuites()).hasSize(2);
        }

        @Test
        @DisplayName("Parses YAML with block-style limits and suites")
        void parsesBlockStyleYaml() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner-java21-junit:latest
                    limits:
                      timeoutSec: 60
                      memoryMb: 512
                    suites:
                      - id: suite-1
                        name: Suite 1
                        points: 100
                        select:
                          classes:
                            - ar.edu.utn.TestOne
                        scoring: proportional
                    """;

            final GradingConfig config = parser.parse(yaml);

            assertThat(config).isNotNull();
            assertThat(config.getLimits().getTimeoutSec()).isEqualTo(60);
            assertThat(config.getLimits().getMemoryMb()).isEqualTo(512);
            assertThat(config.getSuites()).hasSize(1);
        }

        @Test
        @DisplayName("Parses YAML without optional limits")
        void parsesWithoutOptionalLimits() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner-java21-junit:v1
                    suites:
                      - id: suite-only
                        name: Only Suite
                        points: 100
                        select:
                          classes:
                            - MyTest
                        scoring: all_or_nothing
                    """;

            final GradingConfig config = parser.parse(yaml);

            assertThat(config.getLimits()).isNull();
            assertThat(config.getSuites()).hasSize(1);
        }

        @Test
        @DisplayName("Parses via InputStream and Reader overloads")
        void parsesViaStreamsAndReader() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:tag
                    suites:
                      - id: s1
                        name: S1
                        points: 100
                        select:
                          classes: ["A"]
                        scoring: proportional
                    """;
            final ByteArrayInputStream bais = new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8));
            final GradingConfig configStream = parser.parse(bais);
            assertThat(configStream).isNotNull();

            final GradingConfig configReader = parser.parse(new StringReader(yaml));
            assertThat(configReader).isNotNull();
        }
    }

    @Nested
    @DisplayName("Strict rejection of unknown keys")
    class UnknownKeysRejectionTests {

        @Test
        @DisplayName("Rejects root-level unknown property")
        void rejectsRootLevelUnknownProperty() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner-java21-junit:v1
                    unknownRootField: true
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["TestA"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getSuiteId()).isNull();
                        assertThat(ex.getField()).isEqualTo("unknownRootField");
                        assertThat(ex.getMessage()).contains("unknownRootField");
                    });
        }

        @Test
        @DisplayName("Rejects unknown property inside limits")
        void rejectsLimitsUnknownProperty() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner-java21-junit:v1
                    limits:
                      timeoutSec: 120
                      memoryMb: 1024
                      extraLimitOption: 999
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["TestA"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getField()).isEqualTo("extraLimitOption");
                        assertThat(ex.getSuiteId()).isNull();
                        assertThat(ex.getMessage()).contains("extraLimitOption");
                    });
        }

        @Test
        @DisplayName("Rejects unknown property inside suite")
        void rejectsSuiteUnknownProperty() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner-java21-junit:v1
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        unexpectedSuiteProp: "hello"
                        select: { classes: ["TestA"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("s1");
                        assertThat(ex.getField()).isEqualTo("unexpectedSuiteProp");
                        assertThat(ex.getMessage()).contains("unexpectedSuiteProp");
                    });
        }

        @Test
        @DisplayName("Rejects unknown property inside select (e.g. unsupported tags)")
        void rejectsSelectUnknownProperty() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner-java21-junit:v1
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select:
                          classes: ["TestA"]
                          tags: ["smoke"]
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("s1");
                        assertThat(ex.getField()).isEqualTo("tags");
                        assertThat(ex.getMessage()).contains("tags");
                    });
        }
    }

    @Nested
    @DisplayName("Validation Rules (HU-4.1-T2)")
    class ValidationRulesTests {

        @Test
        @DisplayName("Rule 1: Rejects unsupported schemaVersion")
        void rejectsUnsupportedSchemaVersion() {
            final String yamlNull = """
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;
            assertThatThrownBy(() -> parser.parse(yamlNull))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("unsupported version");

            final String yamlV2 = """
                    schemaVersion: 2
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;
            assertThatThrownBy(() -> parser.parse(yamlV2))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("unsupported version");
        }

        @Test
        @DisplayName("Rule 2: Rejects invalid points (<= 0 or null)")
        void rejectsInvalidPoints() {
            final String yamlZero = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: S1
                        points: 0
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;
            assertThatThrownBy(() -> parser.parse(yamlZero))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("invalid points");

            final String yamlNegative = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: S1
                        points: -5
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;
            assertThatThrownBy(() -> parser.parse(yamlNegative))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("invalid points");
        }

        @Test
        @DisplayName("Rule 3: Rejects duplicate suite id")
        void rejectsDuplicateSuiteId() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: basicos
                        name: Casos basicos
                        points: 50
                        select: { classes: ["A"] }
                        scoring: proportional
                      - id: basicos
                        name: Casos basicos bis
                        points: 50
                        select: { classes: ["B"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("duplicate suite");
        }

        @Test
        @DisplayName("Rule 3: Rejects duplicate suite id ignoring case (case-insensitive)")
        void rejectsDuplicateSuiteIdIgnoringCase() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: Basicos
                        name: Casos basicos
                        points: 50
                        select: { classes: ["A"] }
                        scoring: proportional
                      - id: basicos
                        name: Casos basicos bis
                        points: 50
                        select: { classes: ["B"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("basicos");
                        assertThat(ex.getField()).isEqualTo("id");
                        assertThat(ex.getMessage()).contains("duplicate suite");
                    });
        }

        @Test
        @DisplayName("Rule: Rejects invalid suite id format and length")
        void rejectsInvalidSuiteIdFormatAndLength() {
            final String yamlInvalidChars = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: "Tests básicos"
                        name: Casos basicos
                        points: 50
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yamlInvalidChars))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("Tests básicos");
                        assertThat(ex.getField()).isEqualTo("id");
                        assertThat(ex.getMessage()).contains("invalid identifier");
                    });

            final String yamlTrailingDot = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: "suite."
                        name: Casos basicos
                        points: 50
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yamlTrailingDot))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("suite.");
                        assertThat(ex.getField()).isEqualTo("id");
                        assertThat(ex.getMessage()).contains("invalid identifier");
                    });
        }

        @Test
        @DisplayName("Rule: Rejects invalid class name and method name in select")
        void rejectsInvalidClassNameAndMethodName() {
            final String yamlInvalidClass = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: Casos basicos
                        points: 50
                        select: { classes: ["a/b/C"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yamlInvalidClass))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("s1");
                        assertThat(ex.getField()).isEqualTo("select.classes");
                        assertThat(ex.getMessage()).contains("invalid class name");
                    });

            final String yamlInvalidMethod = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: Casos basicos
                        points: 50
                        select: { classes: ["ej4.BasicTest"], methods: ["a.b"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yamlInvalidMethod))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("s1");
                        assertThat(ex.getField()).isEqualTo("select.methods");
                        assertThat(ex.getMessage()).contains("invalid method name");
                    });
        }

        @Test
        @DisplayName("Rule: Rejects methods when multiple classes are specified")
        void rejectsMethodsWithMultipleClasses() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: Casos basicos
                        points: 50
                        select: { classes: ["ej4.BasicTest", "ej4.EdgeTest"], methods: ["m1"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("s1");
                        assertThat(ex.getField()).isEqualTo("select.methods");
                        assertThat(ex.getMessage())
                                .contains("can only be used when exactly one class is specified")
                                .contains("2");
                    });
        }

        @Test
        @DisplayName("Rule 4: Rejects unknown scoring model")
        void rejectsUnknownScoringModel() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["A"] }
                        scoring: average_proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("unknown model");
        }

        @Test
        @DisplayName("Rule 5: Rejects limits exceeding profile maximums")
        void rejectsLimitsExceeded() {
            final String yamlTimeoutExceeded = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    limits: { timeoutSec: 180, memoryMb: 512 }
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;
            assertThatThrownBy(() -> parser.parse(yamlTimeoutExceeded))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("limit exceeded");

            final String yamlMemoryExceeded = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    limits: { timeoutSec: 60, memoryMb: 2048 }
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;
            assertThatThrownBy(() -> parser.parse(yamlMemoryExceeded))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("limit exceeded");

            final String yamlNegativeLimit = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    limits: { timeoutSec: -1, memoryMb: 512 }
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;
            assertThatThrownBy(() -> parser.parse(yamlNegativeLimit))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("limit exceeded");
        }

        @Test
        @DisplayName("Rule 6: Rejects empty select.classes (suite without selection)")
        void rejectsEmptySelectClasses() {
            final String yamlEmptyClasses = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: [] }
                        scoring: proportional
                    """;
            assertThatThrownBy(() -> parser.parse(yamlEmptyClasses))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("suite without selection");

            final String yamlBlankClass = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["   "] }
                        scoring: proportional
                    """;
            assertThatThrownBy(() -> parser.parse(yamlBlankClass))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("suite without selection");
        }

        @Test
        @DisplayName("Rule 7.1: Rejects whole class selected in two suites (test in two suites)")
        void rejectsSameWholeClassInTwoSuites() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: Suite 1
                        points: 50
                        select: { classes: ["ej4.BasicTest"] }
                        scoring: proportional
                      - id: s2
                        name: Suite 2
                        points: 50
                        select: { classes: ["ej4.BasicTest"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("test in two suites");
        }

        @Test
        @DisplayName("Rule 7.2: Rejects whole class in one suite and method of same class in another")
        void rejectsWholeClassAndMethodConflict() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: Suite 1
                        points: 50
                        select: { classes: ["ej4.BasicTest"] }
                        scoring: proportional
                      - id: s2
                        name: Suite 2
                        points: 50
                        select: { classes: ["ej4.BasicTest"], methods: ["testMethodA"] }
                        scoring: all_or_nothing
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("test in two suites");
        }

        @Test
        @DisplayName("Rule 7.3: Rejects method in first suite and whole class in second suite")
        void rejectsMethodFirstThenWholeClassConflict() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: Suite 1
                        points: 50
                        select: { classes: ["ej4.BasicTest"], methods: ["testMethodA"] }
                        scoring: proportional
                      - id: s2
                        name: Suite 2
                        points: 50
                        select: { classes: ["ej4.BasicTest"] }
                        scoring: all_or_nothing
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("test in two suites");
        }

        @Test
        @DisplayName("Rule 7.4: Rejects same method selected in two suites")
        void rejectsSameMethodInTwoSuites() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: Suite 1
                        points: 50
                        select: { classes: ["ej4.EdgeTest"], methods: ["nullInput", "otherMethod"] }
                        scoring: proportional
                      - id: s2
                        name: Suite 2
                        points: 50
                        select: { classes: ["ej4.EdgeTest"], methods: ["nullInput"] }
                        scoring: all_or_nothing
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("test in two suites");
        }

        @Test
        @DisplayName("Rule 7.5: Rejects duplicate method in the same suite")
        void rejectsDuplicateMethodInSameSuite() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: Suite 1
                        points: 50
                        select: { classes: ["ej4.EdgeTest"], methods: ["nullInput", "nullInput"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("s1");
                        assertThat(ex.getField()).isEqualTo("select.methods");
                        assertThat(ex.getMessage()).contains("local conflict");
                    });
        }

        @Test
        @DisplayName("Rule 7.6: Rejects duplicate class in the same suite")
        void rejectsDuplicateClassInSameSuite() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: Suite 1
                        points: 50
                        select: { classes: ["ej4.EdgeTest", "ej4.EdgeTest"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("s1");
                        assertThat(ex.getField()).isEqualTo("select.classes");
                        assertThat(ex.getMessage()).contains("local conflict");
                    });
        }

        @Test
        @DisplayName("Rule 8: Rejects more than 500 total classes across all suites")
        void rejectsMoreThanFiveHundredTotalClasses() {
            final StringBuilder yaml = new StringBuilder("""
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                    """);
            // 6 suites with 84 classes each = 504 classes (> 500)
            for (int s = 1; s <= 6; s++) {
                yaml.append("  - id: s").append(s).append("\n")
                        .append("    name: Suite ").append(s).append("\n")
                        .append("    points: 10\n")
                        .append("    scoring: proportional\n")
                        .append("    select:\n")
                        .append("      classes:\n");
                for (int c = 1; c <= 84; c++) {
                    yaml.append("        - pkg").append(s).append(".TestClass").append(c).append("\n");
                }
            }
            assertThatThrownBy(() -> parser.parse(yaml.toString()))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getField()).isEqualTo("suites");
                        assertThat(ex.getMessage())
                                .contains("limit exceeded")
                                .contains("504")
                                .contains("500");
                    });
        }

        @Test
        @DisplayName("Rule 8: Rejects more than 500 total methods across all suites")
        void rejectsMoreThanFiveHundredTotalMethods() {
            final StringBuilder yaml = new StringBuilder("""
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                    """);
            // 6 suites with 84 methods each = 504 methods (> 500)
            for (int s = 1; s <= 6; s++) {
                yaml.append("  - id: s").append(s).append("\n")
                        .append("    name: Suite ").append(s).append("\n")
                        .append("    points: 10\n")
                        .append("    scoring: proportional\n")
                        .append("    select:\n")
                        .append("      classes: [\"pkg").append(s).append(".TestClass\"]\n")
                        .append("      methods:\n");
                for (int m = 1; m <= 84; m++) {
                    yaml.append("        - testMethod").append(m).append("\n");
                }
            }
            assertThatThrownBy(() -> parser.parse(yaml.toString()))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getField()).isEqualTo("suites");
                        assertThat(ex.getMessage())
                                .contains("limit exceeded")
                                .contains("504")
                                .contains("500");
                    });
        }
    }

    @Nested
    @DisplayName("Syntax, blank and structure validation")
    class SyntaxAndStructureTests {

        @Test
        @DisplayName("Rejects null or blank YAML string")
        void rejectsNullOrBlank() {
            assertThatThrownBy(() -> parser.parse((String) null))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("null or blank");

            assertThatThrownBy(() -> parser.parse("   "))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("null or blank");
        }

        @Test
        @DisplayName("Rejects null InputStream or Reader")
        void rejectsNullStreams() {
            assertThatThrownBy(() -> parser.parse((java.io.InputStream) null))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("input stream must not be null");

            assertThatThrownBy(() -> parser.parse((java.io.Reader) null))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("reader must not be null");
        }

        @Test
        @DisplayName("Rejects empty YAML document (comments only)")
        void rejectsEmptyYaml() {
            assertThatThrownBy(() -> parser.parse("# Just a comment\n"))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("empty or contains no document");
        }

        @Test
        @DisplayName("Rejects invalid YAML syntax")
        void rejectsInvalidYamlSyntax() {
            final String yaml = """
                    schemaVersion: 1
                    profile: [unclosed list
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("Invalid grading YAML syntax");
        }

        @Test
        @DisplayName("Rejects YAML when root is a sequence instead of mapping")
        void rejectsSequenceRoot() {
            final String yaml = """
                    - item1
                    - item2
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class);
        }
    }

    @Nested
    @DisplayName("Readable Error Details (HU-4.1-T3)")
    class ReadableErrorDetailsTests {

        @Test
        @DisplayName("Validation exceptions are instances of InvalidGradingConfigurationException and GradingParseException")
        void validationExceptionsAreInstancesOfCustomException() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: S1
                        points: 0
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .isInstanceOf(GradingParseException.class);
        }

        @Test
        @DisplayName("Invalid points error indicates suite and field")
        void invalidPointsErrorContainsSuiteAndField() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: suite-basica
                        name: Casos Basicos
                        points: 0
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("suite-basica");
                        assertThat(ex.getSuite()).isEqualTo("suite-basica");
                        assertThat(ex.getField()).isEqualTo("points");
                        assertThat(ex.getMessage())
                                .contains("invalid points")
                                .contains("suite-basica")
                                .contains("Casos Basicos")
                                .contains("points");
                    });
        }

        @Test
        @DisplayName("Decimal points (e.g. 10.5) parses successfully with BigDecimal value")
        void decimalPointsErrorContainsSuiteAndField() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: suite-decimal
                        name: Suite Con Decimales
                        points: 10.5
                        select: { classes: ["A"] }
                        scoring: proportional
                      - id: suite-resto
                        name: Suite Resto
                        points: 89.5
                        select: { classes: ["B"] }
                        scoring: proportional
                    """;

            final GradingConfig config = parser.parse(yaml);
            assertThat(config.getSuites()).hasSize(2);
            final GradingSuite suite = config.getSuites().getFirst();
            assertThat(suite.getId()).isEqualTo("suite-decimal");
            assertThat(suite.getPoints()).isEqualByComparingTo(BigDecimal.valueOf(10.5));
            final GradingSuite suiteResto = config.getSuites().get(1);
            assertThat(suiteResto.getId()).isEqualTo("suite-resto");
            assertThat(suiteResto.getPoints()).isEqualByComparingTo(BigDecimal.valueOf(89.5));
        }

        @Test
        @DisplayName("Text points (e.g. 'forty') error indicates suite and field")
        void textPointsErrorContainsSuiteAndField() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: suite-text
                        name: Suite Con Texto
                        points: forty
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("suite-text");
                        assertThat(ex.getField()).isEqualTo("points");
                        assertThat(ex.getMessage())
                                .contains("invalid points")
                                .contains("suite-text")
                                .contains("points");
                    });
        }

        @Test
        @DisplayName("String points (e.g. 'diez') error indicates suite and field")
        void stringPointsErrorContainsSuiteAndField() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: suite-string
                        name: Suite Con String
                        points: "diez"
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("suite-string");
                        assertThat(ex.getField()).isEqualTo("points");
                        assertThat(ex.getMessage())
                                .contains("invalid points")
                                .contains("suite-string")
                                .contains("points");
                    });
        }

        @Test
        @DisplayName("Empty select.classes error indicates suite and field")
        void emptySelectClassesErrorContainsSuiteAndField() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: suite-vacia
                        name: Suite Sin Tests
                        points: 10
                        select: { classes: [] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("suite-vacia");
                        assertThat(ex.getField()).isEqualTo("select.classes");
                        assertThat(ex.getMessage())
                                .contains("suite without selection")
                                .contains("suite-vacia")
                                .contains("Suite Sin Tests")
                                .contains("select.classes");
                    });
        }

        @Test
        @DisplayName("Blank select.classes error indicates suite and field")
        void blankSelectClassesErrorContainsSuiteAndField() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: suite-blank
                        name: Suite Con Blank
                        points: 10
                        select: { classes: ["   "] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("suite-blank");
                        assertThat(ex.getField()).isEqualTo("select.classes");
                        assertThat(ex.getMessage())
                                .contains("suite without selection")
                                .contains("suite-blank")
                                .contains("Suite Con Blank")
                                .contains("select.classes");
                    });
        }

        @Test
        @DisplayName("Duplicate suite id error indicates suite and field")
        void duplicateSuiteIdErrorContainsSuiteAndField() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: suite-dup
                        name: Suite 1
                        points: 50
                        select: { classes: ["A"] }
                        scoring: proportional
                      - id: suite-dup
                        name: Suite 2
                        points: 50
                        select: { classes: ["B"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("suite-dup");
                        assertThat(ex.getField()).isEqualTo("id");
                        assertThat(ex.getMessage())
                                .contains("duplicate suite")
                                .contains("suite-dup")
                                .contains("id");
                    });
        }

        @Test
        @DisplayName("Unknown scoring error indicates suite and field")
        void unknownScoringErrorContainsSuiteAndField() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: suite-scoring
                        name: Suite Scoring Raro
                        points: 10
                        select: { classes: ["A"] }
                        scoring: promedio_raro
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("suite-scoring");
                        assertThat(ex.getField()).isEqualTo("scoring");
                        assertThat(ex.getMessage())
                                .contains("unknown model")
                                .contains("suite-scoring")
                                .contains("Suite Scoring Raro")
                                .contains("scoring");
                    });
        }

        @Test
        @DisplayName("Test overlap error indicates suite and field")
        void testOverlapErrorContainsSuiteAndField() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: suite-a
                        name: Suite A
                        points: 50
                        select: { classes: ["com.example.TestOne"] }
                        scoring: proportional
                      - id: suite-b
                        name: Suite B
                        points: 50
                        select: { classes: ["com.example.TestOne"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("suite-b");
                        assertThat(ex.getField()).isEqualTo("select.classes");
                        assertThat(ex.getMessage())
                                .contains("test in two suites")
                                .contains("suite-b")
                                .contains("Suite B")
                                .contains("suite-a")
                                .contains("select.classes");
                    });
        }

        @Test
        @DisplayName("Method overlap error indicates suite and field")
        void methodOverlapErrorContainsSuiteAndField() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: suite-a
                        name: Suite A
                        points: 50
                        select: { classes: ["com.example.TestOne"] }
                        scoring: proportional
                      - id: suite-b
                        name: Suite B
                        points: 50
                        select: { classes: ["com.example.TestOne"], methods: ["testA"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("suite-b");
                        assertThat(ex.getField()).isEqualTo("select.methods");
                        assertThat(ex.getMessage())
                                .contains("test in two suites")
                                .contains("suite-b")
                                .contains("suite-a")
                                .contains("select.methods");
                    });
        }

        @Test
        @DisplayName("Nested class overlap error indicates suite and field")
        void nestedClassOverlapErrorContainsSuiteAndField() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: suite-a
                        name: Suite A
                        points: 50
                        select: { classes: ["com.example.Outer"] }
                        scoring: proportional
                      - id: suite-b
                        name: Suite B
                        points: 50
                        select: { classes: ["com.example.Outer$Inner"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("suite-b");
                        assertThat(ex.getField()).isEqualTo("select.classes");
                        assertThat(ex.getMessage())
                                .contains("test in two suites")
                                .contains("suite-b")
                                .contains("suite-a")
                                .contains("select.classes");
                    });
        }

        @Test
        @DisplayName("Limits timeout exceeded error indicates field")
        void limitsTimeoutExceededErrorContainsField() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    limits: { timeoutSec: 180, memoryMb: 512 }
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getField()).isEqualTo("limits.timeoutSec");
                        assertThat(ex.getMessage())
                                .contains("limit exceeded")
                                .contains("limits.timeoutSec");
                    });
        }

        @Test
        @DisplayName("Limits memoryMb exceeded error indicates field")
        void limitsMemoryExceededErrorContainsField() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    limits: { timeoutSec: 60, memoryMb: 2048 }
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getField()).isEqualTo("limits.memoryMb");
                        assertThat(ex.getMessage())
                                .contains("limit exceeded")
                                .contains("limits.memoryMb");
                    });
        }

        @Test
        @DisplayName("Unsupported schemaVersion error indicates field")
        void unsupportedSchemaVersionErrorContainsField() {
            final String yaml = """
                    schemaVersion: 2
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getField()).isEqualTo("schemaVersion");
                        assertThat(ex.getMessage())
                                .contains("unsupported version")
                                .contains("schemaVersion");
                    });
        }

        @Test
        @DisplayName("Missing profile error indicates field")
        void missingProfileIndicatesField() {
            final String yamlNoProfile = """
                    schemaVersion: 1
                    image: runner:v1
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;
            assertThatThrownBy(() -> parser.parse(yamlNoProfile))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getField()).isEqualTo("profile");
                        assertThat(ex.getMessage()).contains("profile");
                    });
        }

        @Test
        @DisplayName("Missing image in grading.yml is accepted and config.getImage() is null")
        void missingImageIsAccepted() {
            final String yamlNoImage = """
                    schemaVersion: 1
                    profile: java21-junit
                    suites:
                      - id: s1
                        name: S1
                        points: 100
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;
            final GradingConfig config = parser.parse(yamlNoImage);
            assertThat(config).isNotNull();
            assertThat(config.getImage()).isNull();
        }

        @Test
        @DisplayName("Blank or null image in grading.yml is treated as absent")
        void blankImageIsTreatedAsAbsent() {
            final String yamlBlankImage = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: "   "
                    suites:
                      - id: s1
                        name: S1
                        points: 100
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;
            final GradingConfig configBlank = parser.parse(yamlBlankImage);
            assertThat(configBlank.getImage()).isNull();

            final String yamlNullImage = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: ~
                    suites:
                      - id: s1
                        name: S1
                        points: 100
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;
            final GradingConfig configNull = parser.parse(yamlNullImage);
            assertThat(configNull.getImage()).isNull();
        }

        @Test
        @DisplayName("Non-text image is rejected indicating field 'image'")
        void nonTextImageIsRejectedOnField() {
            final String yamlNumberImage = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: 123
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;
            assertThatThrownBy(() -> parser.parse(yamlNumberImage))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getField()).isEqualTo("image");
                        assertThat(ex.getMessage()).contains("field 'image' must be text");
                    });

            final String yamlListImage = """
                    schemaVersion: 1
                    profile: java21-junit
                    image:
                      - tag1
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;
            assertThatThrownBy(() -> parser.parse(yamlListImage))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getField()).isEqualTo("image");
                        assertThat(ex.getMessage()).contains("field 'image' must be text");
                    });

            final String yamlMapImage = """
                    schemaVersion: 1
                    profile: java21-junit
                    image:
                      name: tag1
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;
            assertThatThrownBy(() -> parser.parse(yamlMapImage))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getField()).isEqualTo("image");
                        assertThat(ex.getMessage()).contains("field 'image' must be text");
                    });
        }

        @Test
        @DisplayName("Declared image is kept as declared and never validated")
        void declaredImageIsKeptButNeverValidated() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: S1
                        points: 100
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;
            final GradingConfig config = parser.parse(yaml);
            assertThat(config.getImage()).isEqualTo("runner:v1");
        }

        @Test
        @DisplayName("Rejects unsupported profile without limits indicating field 'profile'")
        void rejectsUnsupportedProfileWithoutLimits() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junti
                    image: runner:v1
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getSuiteId()).isNull();
                        assertThat(ex.getField()).isEqualTo("profile");
                        assertThat(ex.getMessage())
                                .contains("unsupported profile")
                                .contains("java21-junti");
                    });
        }

        @Test
        @DisplayName("Rejects unsupported profile with limits indicating field 'profile'")
        void rejectsUnsupportedProfileWithLimits() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junti
                    image: runner:v1
                    limits:
                      timeoutSec: 60
                      memoryMb: 512
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getSuiteId()).isNull();
                        assertThat(ex.getField()).isEqualTo("profile");
                        assertThat(ex.getMessage())
                                .contains("unsupported profile")
                                .contains("java21-junti");
                    });
        }

        @Test
        @DisplayName("Accepts custom registered profile via custom limit policy")
        void acceptsCustomRegisteredProfile() {
            final GradingProfileFixtures.InMemoryGradingProfileCatalog customCatalog = GradingProfileFixtures.catalog();
            final GradingProfile custom = GradingProfileFixtures.withoutMinimums("custom-lang", "Custom", true,
                    GradingProfileFixtures.TEST_IMAGE, null, null,
                    BigDecimal.ONE, 256, 60, 512, 90, 768,
                    List.of(60, 90), List.of(512, 768),
                    GradingProfileFixtures.JAVA21_DEFAULT.cardTypes(), null);
            customCatalog.register(custom);
            final GradingProfileLimitPolicy customPolicy = GradingProfileFixtures.policy(customCatalog);

            final String yaml = """
                    schemaVersion: 1
                    profile: custom-lang
                    image: runner:v1
                    limits:
                      timeoutSec: 60
                      memoryMb: 512
                    suites:
                      - id: s1
                        name: S1
                        points: 100
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;

            final GradingConfig config = parser.parse(yaml, customPolicy);
            assertThat(config).isNotNull();
            assertThat(config.getProfile()).isEqualTo("custom-lang");
        }

        @Test
        @DisplayName("Unknown YAML property error populates field")
        void unknownPropertyErrorExtractsField() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    unknownRootProperty: 123
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .satisfies(thrown -> {
                        final GradingParseException ex = (GradingParseException) thrown;
                        assertThat(ex.getField()).isEqualTo("unknownRootProperty");
                        assertThat(ex.getMessage()).contains("unknownRootProperty");
                    });
        }

        @Test
        @DisplayName("Unknown property inside suite populates suite and field")
        void unknownPropertyInSuiteErrorPopulatesSuiteAndField() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: suite-unknown-prop
                        name: Suite Con Propiedad Desconocida
                        points: 10
                        unexpectedSuiteProp: "someValue"
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("suite-unknown-prop");
                        assertThat(ex.getField()).isEqualTo("unexpectedSuiteProp");
                        assertThat(ex.getMessage())
                                .contains("unknown key")
                                .contains("unexpectedSuiteProp")
                                .contains("suite-unknown-prop");
                    });
        }

        @Test
        @DisplayName("Unknown property inside limits populates field and has null suiteId")
        void unknownPropertyInLimitsErrorPopulatesField() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    limits:
                      timeoutSec: 120
                      extraLimitOption: 999
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getSuiteId()).isNull();
                        assertThat(ex.getField()).isEqualTo("extraLimitOption");
                        assertThat(ex.getMessage())
                                .contains("unknown key")
                                .contains("extraLimitOption");
                    });
        }

        @Test
        @DisplayName("Non-integer limits timeoutSec populates limits field")
        void nonIntegerLimitsTimeoutErrorPopulatesField() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    limits:
                      timeoutSec: 10.5
                    suites:
                      - id: s1
                        name: S1
                        points: 10
                        select: { classes: ["A"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getSuiteId()).isNull();
                        assertThat(ex.getField()).isEqualTo("limits.timeoutSec");
                        assertThat(ex.getMessage())
                                .contains("limit exceeded")
                                .contains("limits.timeoutSec");
                    });
        }
    }

    @Nested
    @DisplayName("Points are relative weights: any positive total is accepted (#722)")
    class PointsTotalTests {

        private String yamlWithPoints(final int first, final int second) {
            return """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: Suite 1
                        points: %d
                        select: { classes: ["ej4.BasicTest"] }
                        scoring: proportional
                      - id: s2
                        name: Suite 2
                        points: %d
                        select: { classes: ["ej4.EdgeTest"] }
                        scoring: proportional
                    """.formatted(first, second);
        }

        @Test
        @DisplayName("Accepts totals other than 100 (below and above), through parse and validateAndParse")
        void acceptsAnyTotalBecausePointsAreRelativeWeights() {
            assertThat(parser.parse(yamlWithPoints(49, 50)).getSuites()).hasSize(2);
            assertThat(parser.parse(yamlWithPoints(51, 50)).getSuites()).hasSize(2);
            assertThat(parser.validateAndParse(yamlWithPoints(10, 10)).getSuites()).hasSize(2);
        }

        @Test
        @DisplayName("Accepts a total of exactly 100, through parse and validateAndParse")
        void acceptsExactly100() {
            final GradingConfig parsed = parser.parse(yamlWithPoints(40, 60));
            final GradingConfig validated = parser.validateAndParse(yamlWithPoints(40, 60));

            assertThat(parsed.getSuites()).extracting(GradingSuite::getPoints)
                    .containsExactly(BigDecimal.valueOf(40), BigDecimal.valueOf(60));
            assertThat(validated).isEqualTo(parsed);
        }

        @Test
        @DisplayName("An overlap is reported as such")
        void otherErrorsWinOverTheSumError() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner:v1
                    suites:
                      - id: s1
                        name: Suite 1
                        points: 10
                        select: { classes: ["ej4.BasicTest"] }
                        scoring: proportional
                      - id: s2
                        name: Suite 2
                        points: 10
                        select: { classes: ["ej4.BasicTest"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("test in two suites")
                    .satisfies(thrown -> assertThat(thrown.getMessage()).doesNotContain("points sum"));
        }
    }

    @Nested
    @DisplayName("parseStored: structural validation without live catalog policy")
    class ParseStoredTests {

        private final GradingConfigParser parser = GradingProfileFixtures.parser();

        @Test
        @DisplayName("Parses valid stored YAML successfully")
        void parsesValidStoredYaml() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    suites:
                      - id: basicos
                        name: Casos básicos
                        points: 100
                        select:
                          classes: [ej4.BasicTest]
                        scoring: proportional
                    """;
            final GradingConfig config = parser.parseStored(yaml);
            assertThat(config).isNotNull();
            assertThat(config.getProfile()).isEqualTo("java21-junit");
            assertThat(config.getSuites()).hasSize(1);
        }

        @Test
        @DisplayName("Allows stored profile that does not exist in the catalog")
        void allowsNonExistentProfileInCatalog() {
            final String yaml = """
                    schemaVersion: 1
                    profile: custom-unknown-profile
                    suites:
                      - id: basicos
                        name: Casos básicos
                        points: 100
                        select:
                          classes: [ej4.BasicTest]
                        scoring: proportional
                    """;
            final GradingConfig config = parser.parseStored(yaml);
            assertThat(config.getProfile()).isEqualTo("custom-unknown-profile");
        }

        @Test
        @DisplayName("Allows stored limits exceeding current catalog maxima")
        void allowsStoredLimitsExceedingCatalogMaxima() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    limits:
                      timeoutSec: 999
                      memoryMb: 8192
                    suites:
                      - id: basicos
                        name: Casos básicos
                        points: 100
                        select:
                          classes: [ej4.BasicTest]
                        scoring: proportional
                    """;
            final GradingConfig config = parser.parseStored(yaml);
            assertThat(config.getLimits().getTimeoutSec()).isEqualTo(999);
            assertThat(config.getLimits().getMemoryMb()).isEqualTo(8192);
        }

        @Test
        @DisplayName("Allows points total other than 100 on stored config and on validateAndParse (#722)")
        void allowsPointsTotalOtherThan100OnStoredConfig() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    suites:
                      - id: basicos
                        name: Casos básicos
                        points: 50
                        select:
                          classes: [ej4.BasicTest]
                        scoring: proportional
                    """;
            final GradingConfig config = parser.parseStored(yaml);
            assertThat(config).isNotNull();
            assertThat(config.getSuites()).hasSize(1);
            assertThat(config.getSuites().get(0).getPoints()).isEqualByComparingTo(BigDecimal.valueOf(50));

            assertThat(parser.validateAndParse(yaml).getSuites()).hasSize(1);
        }

        @Test
        @DisplayName("Allows overlapping suites on stored config while validateAndParse rejects it")
        void allowsOverlappingSuitesOnStoredConfig() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    suites:
                      - id: s1
                        name: Suite 1
                        points: 60
                        select:
                          classes: [ej4.BasicTest]
                        scoring: proportional
                      - id: s2
                        name: Suite 2
                        points: 40
                        select:
                          classes: [ej4.BasicTest]
                        scoring: proportional
                    """;
            final GradingConfig config = parser.parseStored(yaml);
            assertThat(config).isNotNull();
            assertThat(config.getSuites()).hasSize(2);

            assertThatThrownBy(() -> parser.validateAndParse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .hasMessageContaining("test in two suites");
        }

        @Test
        @DisplayName("Enforces positive limits bounds on stored config")
        void enforcesPositiveLimits() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    limits:
                      timeoutSec: -5
                    suites:
                      - id: basicos
                        name: Casos básicos
                        points: 100
                        select:
                          classes: [ej4.BasicTest]
                        scoring: proportional
                    """;
            assertThatThrownBy(() -> parser.parseStored(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .hasMessageContaining("limit exceeded");
        }
    }

    @Test
    @DisplayName("Single catalog lookup per validation when parsing YAML with limits")
    void singleCatalogLookupPerValidation() {
        final GradingProfileCatalog catalog = mock(GradingProfileCatalog.class);
        when(catalog.find("java21-junit")).thenReturn(Optional.of(GradingProfileFixtures.JAVA21_DEFAULT));
        final GradingProfileLimitPolicy limitPolicy = new GradingProfileLimitPolicy(catalog);
        final GradingYamlParser customParser = new GradingYamlParser(limitPolicy);

        final String yaml = """
                schemaVersion: 1
                profile: java21-junit
                limits:
                  timeoutSec: 60
                  memoryMb: 512
                suites:
                  - id: basicos
                    name: Casos básicos
                    points: 100
                    select:
                      classes: [ej4.BasicTest]
                    scoring: proportional
                """;

        customParser.validateAndParse(yaml);

        verify(catalog, times(1)).find("java21-junit");
    }

    @Nested
    @DisplayName("Visibility: accept and validate suites[].visibility (HU-8.4-T1)")
    class VisibilityTests {

        @Test
        @DisplayName("Parses each of the three valid visibility values")
        void parsesEachOfTheThreeValues() {
            for (final SuiteVisibility expected : SuiteVisibility.values()) {
                final String yaml = """
                        schemaVersion: 1
                        profile: java21-junit
                        image: runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa
                        suites:
                          - id: s1
                            name: S1
                            points: 100
                            select: { classes: ["TestA"] }
                            scoring: proportional
                            visibility: %s
                        """.formatted(expected.getValue());

                final GradingConfig config = parser.validateAndParse(yaml);
                assertThat(config.getSuites()).hasSize(1);
                assertThat(config.getSuites().get(0).getVisibility()).isEqualTo(expected);
            }
        }

        @Test
        @DisplayName("Defaults to tests when the key is absent")
        void defaultsToTestsWhenTheKeyIsAbsent() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa
                    suites:
                      - id: s1
                        name: S1
                        points: 100
                        select: { classes: ["TestA"] }
                        scoring: proportional
                    """;

            final GradingConfig config = parser.validateAndParse(yaml);
            assertThat(config.getSuites().get(0).getVisibility()).isEqualTo(SuiteVisibility.TESTS);
        }

        @Test
        @DisplayName("Explicit null means the default (tests)")
        void explicitNullMeansTheDefault() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa
                    suites:
                      - id: s1
                        name: S1
                        points: 100
                        select: { classes: ["TestA"] }
                        scoring: proportional
                        visibility: null
                    """;

            final GradingConfig config = parser.validateAndParse(yaml);
            assertThat(config.getSuites().get(0).getVisibility()).isEqualTo(SuiteVisibility.TESTS);
        }

        @ParameterizedTest
        @ValueSource(strings = {"hidden", "Tests", " score", "SCORE", ""})
        @DisplayName("Rejects unknown or non-exact string visibility values")
        void rejectsUnknownValues(final String invalid) {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa
                    suites:
                      - id: s1
                        name: S1
                        points: 100
                        select: { classes: ["TestA"] }
                        scoring: proportional
                        visibility: "%s"
                    """.formatted(invalid);

            assertThatThrownBy(() -> parser.validateAndParse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("s1");
                        assertThat(ex.getField()).isEqualTo("visibility");
                        assertThat(ex.getMessage()).contains("unknown visibility")
                                .contains("Allowed: tests, status, score");
                    });
        }

        @Test
        @DisplayName("Rejects non-text visibility values (number, boolean, list)")
        void rejectsNonTextValues() {
            final List<String> nonTextSnippets = List.of("1", "true", "[score]");
            for (final String snippet : nonTextSnippets) {
                final String yaml = """
                        schemaVersion: 1
                        profile: java21-junit
                        image: runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa
                        suites:
                          - id: s1
                            name: S1
                            points: 100
                            select: { classes: ["TestA"] }
                            scoring: proportional
                            visibility: %s
                        """.formatted(snippet);

                assertThatThrownBy(() -> parser.validateAndParse(yaml))
                        .as("Expected rejection for non-text snippet: %s", snippet)
                        .isInstanceOf(InvalidGradingConfigurationException.class)
                        .satisfies(thrown -> {
                            final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                            assertThat(ex.getSuiteId()).isEqualTo("s1");
                            assertThat(ex.getField()).isEqualTo("visibility");
                            assertThat(ex.getMessage()).contains("unknown visibility")
                                    .contains("Allowed: tests, status, score");
                        });
            }
        }

        @Test
        @DisplayName("Error carries suiteId, field, and lists allowed options")
        void errorCarriesSuiteIdAndField() {
            final String yaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa
                    suites:
                      - id: s1
                        name: Suite Uno
                        points: 100
                        select: { classes: ["TestA"] }
                        scoring: proportional
                        visibility: "unknown_value"
                    """;

            assertThatThrownBy(() -> parser.validateAndParse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("s1");
                        assertThat(ex.getField()).isEqualTo("visibility");
                        assertThat(ex.getMessage()).contains("unknown visibility: field 'visibility' with value 'unknown_value'")
                                .contains("in suite 's1 ('Suite Uno')'")
                                .contains("Allowed: tests, status, score");
                    });
        }

        @Test
        @DisplayName("Visibility outside a suite is still an unknown key (at root and inside select)")
        void visibilityOutsideASuiteIsStillAnUnknownKey() {
            final String rootYaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa
                    visibility: tests
                    suites:
                      - id: s1
                        name: S1
                        points: 100
                        select: { classes: ["TestA"] }
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.validateAndParse(rootYaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getSuiteId()).isNull();
                        assertThat(ex.getField()).isEqualTo("visibility");
                        assertThat(ex.getMessage()).contains("unknown key: field 'visibility'");
                    });

            final String selectYaml = """
                    schemaVersion: 1
                    profile: java21-junit
                    image: runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa
                    suites:
                      - id: s1
                        name: S1
                        points: 100
                        select:
                          classes: ["TestA"]
                          visibility: tests
                        scoring: proportional
                    """;

            assertThatThrownBy(() -> parser.validateAndParse(selectYaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getField()).isEqualTo("visibility");
                        assertThat(ex.getMessage()).contains("unknown key: field 'visibility'");
                    });
        }
    }
}

