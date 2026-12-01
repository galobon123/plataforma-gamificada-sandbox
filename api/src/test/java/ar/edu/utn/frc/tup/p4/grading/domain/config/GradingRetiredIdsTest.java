package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The optional root key {@code retiredIds} reserves the ids of deleted suites: a suite cannot take one back.
 */
class GradingRetiredIdsTest {

    private static final String BODY = """
            profile: java21-junit
            limits:
              timeoutSec: 60
              memoryMb: 512
            suites:
              - id: basicos
                name: "Casos basicos"
                points: 40
                select: { classes: ["ej4.BasicTest"] }
                scoring: proportional
              - id: bordes
                name: "Casos borde"
                points: 60
                select: { classes: ["ej4.EdgeTest"] }
                scoring: all_or_nothing
            """;

    private static final String HEAD = "schemaVersion: 1\n";

    private final GradingProfileLimitPolicy policy = GradingProfileFixtures.policy();
    private final GradingYamlParser parser = new GradingYamlParser(policy);

    private static String withRetired(final String retiredYaml) {
        return HEAD + retiredYaml + BODY;
    }

    @Test
    @DisplayName("a config without retiredIds has none")
    void defaultsToNone() {
        assertThat(parser.parse(HEAD + BODY).getRetiredIds()).isEmpty();
    }

    @Test
    @DisplayName("retiredIds are parsed in order")
    void parsesTheList() {
        final GradingConfig config = parser.parse(withRetired("retiredIds: [viejo, otro.1]\n"));

        assertThat(config.getRetiredIds()).containsExactly("viejo", "otro.1");
        assertThat(GradingConfigChecker.check(withRetired("retiredIds: [viejo, otro.1]\n"), policy).issues()).isEmpty();
    }

    @Test
    @DisplayName("an empty list is the same as no list")
    void emptyListIsFine() {
        assertThat(parser.parse(withRetired("retiredIds: []\n")).getRetiredIds()).isEmpty();
        assertThat(GradingConfigChecker.check(withRetired("retiredIds: []\n"), policy).issues()).isEmpty();
    }

    @Test
    @DisplayName("explicit null retiredIds is accepted as empty")
    void explicitNullIsAccepted() {
        assertThat(parser.parse(withRetired("retiredIds: null\n")).getRetiredIds()).isEmpty();
        assertThat(GradingConfigChecker.check(withRetired("retiredIds: null\n"), policy).issues()).isEmpty();
    }

    @Test
    @DisplayName("explicit tilde null retiredIds is accepted as empty")
    void tildeNullIsAccepted() {
        assertThat(parser.parse(withRetired("retiredIds: ~\n")).getRetiredIds()).isEmpty();
        assertThat(GradingConfigChecker.check(withRetired("retiredIds: ~\n"), policy).issues()).isEmpty();
    }

    @Test
    @DisplayName("retiredIds containing null entry is rejected with INVALID_FORMAT")
    void listWithNullEntryIsRejected() {
        final String yaml = withRetired("retiredIds: [null]\n");

        assertThatThrownBy(() -> parser.parse(yaml))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> assertThat(((InvalidGradingConfigurationException) ex).getField())
                        .isEqualTo("retiredIds[0]"));
        assertThat(GradingConfigChecker.check(yaml, policy).issues())
                .containsExactly(new GradingIssue("retiredIds[0]", GradingRule.INVALID_FORMAT, Map.of()));
    }

    @Test
    @DisplayName("retiredIds with null in between valid ids is rejected with exact index")
    void listWithNullInMiddleIsRejected() {
        final String yaml = withRetired("retiredIds: [ok, null, otro]\n");

        assertThatThrownBy(() -> parser.parse(yaml))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> assertThat(((InvalidGradingConfigurationException) ex).getField())
                        .isEqualTo("retiredIds[1]"));
        assertThat(GradingConfigChecker.check(yaml, policy).issues())
                .containsExactly(new GradingIssue("retiredIds[1]", GradingRule.INVALID_FORMAT, Map.of()));
    }

    @Test
    @DisplayName("an uppercase suite id matching lowercase retired id is rejected")
    void rejectsUppercaseSuiteIdMatchingLowercaseRetiredId() {
        final String yaml = (HEAD + "retiredIds: [basicos]\n" + BODY)
                .replace("id: basicos", "id: BASICOS");

        assertThatThrownBy(() -> parser.parse(yaml))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> assertThat(((InvalidGradingConfigurationException) ex).getField())
                        .isEqualTo("id"));
        assertThat(GradingConfigChecker.check(yaml, policy).issues())
                .containsExactly(new GradingIssue("suites[0].id", GradingRule.ID_RETIRED, Map.of()));
    }

    @Test
    @DisplayName("mixed-case suite id matching mixed-case retired id is rejected")
    void rejectsMixedCaseMatch() {
        final String yaml = (HEAD + "retiredIds: [MiSuite.1]\n" + BODY)
                .replace("id: basicos", "id: misuite.1");

        assertThatThrownBy(() -> parser.parse(yaml))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> assertThat(((InvalidGradingConfigurationException) ex).getField())
                        .isEqualTo("id"));
        assertThat(GradingConfigChecker.check(yaml, policy).issues())
                .containsExactly(new GradingIssue("suites[0].id", GradingRule.ID_RETIRED, Map.of()));
    }

    @Test
    @DisplayName("exactly 1000 retired ids is accepted")
    void exactlyMaxRetiredIdsIsAccepted() {
        final List<String> ids = IntStream.rangeClosed(1, 1000).mapToObj(i -> "r" + i).toList();
        final String yaml = withRetired("retiredIds: [" + String.join(", ", ids) + "]\n");

        final GradingConfig config = parser.parse(yaml);
        assertThat(config.getRetiredIds()).hasSize(1000);
        assertThat(GradingConfigChecker.check(yaml, policy).issues()).isEmpty();
    }

    @Test
    @DisplayName("retired id ending with dot is rejected")
    void retiredIdEndingWithDotIsRejected() {
        final String yaml = withRetired("retiredIds: [bad.]\n");

        assertThatThrownBy(() -> parser.parse(yaml))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> assertThat(((InvalidGradingConfigurationException) ex).getField())
                        .isEqualTo("retiredIds[0]"));
        assertThat(GradingConfigChecker.check(yaml, policy).issues())
                .containsExactly(new GradingIssue("retiredIds[0]", GradingRule.INVALID_FORMAT, Map.of()));
    }

    @Test
    @DisplayName("retired id exceeding maximum length is rejected")
    void retiredIdExceedingMaxLengthIsRejected() {
        final String longId = "a".repeat(GradingSuite.MAX_ID_LENGTH + 1);
        final String yaml = withRetired("retiredIds: [" + longId + "]\n");

        assertThatThrownBy(() -> parser.parse(yaml))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> assertThat(((InvalidGradingConfigurationException) ex).getField())
                        .isEqualTo("retiredIds[0]"));
        assertThat(GradingConfigChecker.check(yaml, policy).issues())
                .containsExactly(new GradingIssue("retiredIds[0]", GradingRule.INVALID_FORMAT, Map.of()));
    }

    @Test
    @DisplayName("GradingConfigValidator rejects a configuration when a suite reuses a retired id")
    void validatorRejectsSuiteWithRetiredId() {
        final GradingConfig config = parser.parse(withRetired("retiredIds: [otro]\n"));
        final GradingConfig invalidConfig = new GradingConfig(
                config.getSchemaVersion(), config.getProfile(), config.getImage(),
                config.getLimits(), config.getSuites(), List.of("BASICOS"));

        assertThatThrownBy(() -> GradingConfigValidator.validate(invalidConfig, policy))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> {
                    final InvalidGradingConfigurationException parseEx = (InvalidGradingConfigurationException) ex;
                    assertThat(parseEx.getField()).isEqualTo("id");
                    assertThat(parseEx.getMessage()).contains("retired id");
                });
    }

    @Test
    @DisplayName("a suite that takes a retired id back is rejected, ignoring case")
    void rejectsASuiteWithARetiredId() {
        final String yaml = withRetired("retiredIds: [BASICOS]\n");

        assertThatThrownBy(() -> parser.parse(yaml))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> assertThat(((InvalidGradingConfigurationException) ex).getField())
                        .isEqualTo("id"));
        assertThat(GradingConfigChecker.check(yaml, policy).issues())
                .containsExactly(new GradingIssue("suites[0].id", GradingRule.ID_RETIRED, Map.of()));
    }

    @Test
    @DisplayName("retiredIds must be a list")
    void mustBeAList() {
        final String yaml = withRetired("retiredIds: viejo\n");

        assertThatThrownBy(() -> parser.parse(yaml)).isInstanceOf(InvalidGradingConfigurationException.class);
        assertThat(GradingConfigChecker.check(yaml, policy).issues())
                .containsExactly(new GradingIssue("retiredIds", GradingRule.INVALID_FORMAT, Map.of()));
    }

    @Test
    @DisplayName("every retired id follows the suite id format")
    void idsFollowTheSuiteFormat() {
        final String yaml = withRetired("retiredIds: [ok, \"bad id!\"]\n");

        assertThatThrownBy(() -> parser.parse(yaml)).isInstanceOf(InvalidGradingConfigurationException.class);
        assertThat(GradingConfigChecker.check(yaml, policy).issues())
                .containsExactly(new GradingIssue("retiredIds[1]", GradingRule.INVALID_FORMAT, Map.of()));
    }

    @Test
    @DisplayName("an id retired twice, ignoring case, is a duplicate entry")
    void duplicatesAreRejected() {
        final String yaml = withRetired("retiredIds: [viejo, VIEJO]\n");

        assertThatThrownBy(() -> parser.parse(yaml)).isInstanceOf(InvalidGradingConfigurationException.class);
        assertThat(GradingConfigChecker.check(yaml, policy).issues())
                .containsExactly(new GradingIssue("retiredIds[1]", GradingRule.DUPLICATE_ENTRY, Map.of()));
    }

    @Test
    @DisplayName("at most 1000 ids can be retired")
    void capsTheList() {
        final List<String> ids = IntStream.rangeClosed(1, 1001).mapToObj(i -> "r" + i).toList();
        final String yaml = withRetired("retiredIds: [" + String.join(", ", ids) + "]\n");

        assertThatThrownBy(() -> parser.parse(yaml)).isInstanceOf(InvalidGradingConfigurationException.class);
        assertThat(GradingConfigChecker.check(yaml, policy).issues())
                .containsExactly(new GradingIssue("retiredIds", GradingRule.TOO_LONG, Map.of("max", 1000, "actual", 1001)));
    }

    @Test
    @DisplayName("uppercase retired ids are preserved in parsed list")
    void preservesUppercaseIdsInParsedList() {
        final GradingConfig config = parser.parse(withRetired("retiredIds: [VIEJO_TEST, OTRO-1]\n"));
        assertThat(config.getRetiredIds()).containsExactly("VIEJO_TEST", "OTRO-1");
        assertThat(GradingConfigChecker.check(withRetired("retiredIds: [VIEJO_TEST, OTRO-1]\n"), policy).issues()).isEmpty();
    }

    @Test
    @DisplayName("YAML with duplicate retiredIds root key is rejected as syntax error")
    void duplicateRetiredIdsKeyIsRejected() {
        final String yaml = HEAD + "retiredIds: [viejo1]\nretiredIds: [viejo2]\n" + BODY;

        assertThatThrownBy(() -> parser.parse(yaml)).isInstanceOf(GradingParseException.class);
        assertThat(GradingConfigChecker.check(yaml, policy).issues())
                .extracting(GradingIssue::rule)
                .contains(GradingRule.YAML_SYNTAX);
    }
}
