package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Every rule of the checker reports its field path and its params (HU-8.3-T3).
 */
class GradingConfigCheckerTest {

    private static final String VALID = """
            schemaVersion: 1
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

    private final GradingProfileLimitPolicy policy = GradingProfileFixtures.policy();

    static Stream<Arguments> oneRulePerDraft() {
        return Stream.of(
                row("missing schemaVersion", VALID.replace("schemaVersion: 1\n", ""),
                        "schemaVersion", GradingRule.REQUIRED, Map.of()),
                row("invalid id", VALID.replace("id: basicos", "id: \"bad id!\""),
                        "suites[0].id", GradingRule.INVALID_FORMAT, Map.of()),
                row("id over 64 characters", VALID.replace("id: basicos", "id: " + "a".repeat(65)),
                        "suites[0].id", GradingRule.TOO_LONG, Map.of("max", 64)),
                row("name over 100 characters", VALID.replace("name: \"Casos basicos\"", "name: " + "n".repeat(101)),
                        "suites[0].name", GradingRule.TOO_LONG, Map.of("max", 100)),
                row("over 500 classes in total", manyClasses(),
                        "suites", GradingRule.TOO_LONG, Map.of("max", 500, "actual", 540, "scope", "total_classes")),
                row("unknown root key", VALID + "extra: true\n",
                        "extra", GradingRule.UNKNOWN_KEY, Map.of()),
                row("unknown limits key", VALID.replace("memoryMb: 512", "memoryMb: 512\n  cpu: 2"),
                        "limits.cpu", GradingRule.UNKNOWN_KEY, Map.of()),
                row("schemaVersion 2", VALID.replace("schemaVersion: 1", "schemaVersion: 2"),
                        "schemaVersion", GradingRule.UNSUPPORTED_SCHEMA_VERSION, Map.of("supported", 1)),
                row("unknown profile", VALID.replace("profile: java21-junit", "profile: cobol-85"),
                        "profile", GradingRule.UNSUPPORTED_PROFILE, Map.of()),
                row("points of 0", VALID.replace("points: 40", "points: 0"),
                        "suites[0].points", GradingRule.NON_POSITIVE, Map.of("min", 1)),
                row("timeout over the profile cap", VALID.replace("timeoutSec: 60", "timeoutSec: 999"),
                        "limits.timeoutSec", GradingRule.LIMIT_EXCEEDED, Map.of("max", 120)),
                row("unknown scoring", VALID.replace("scoring: proportional", "scoring: lenient"),
                        "suites[0].scoring", GradingRule.UNKNOWN_SCORING,
                        Map.of("allowed", List.of("proportional", "all_or_nothing"))),
                row("unknown visibility", VALID.replace("scoring: proportional", "scoring: proportional\n    visibility: hidden"),
                        "suites[0].visibility", GradingRule.UNKNOWN_VISIBILITY,
                        Map.of("allowed", List.of("tests", "status", "score"))),
                row("duplicate suite id ignoring case", VALID.replace("id: bordes", "id: BASICOS"),
                        "suites[1].id", GradingRule.DUPLICATE_ID, Map.of("otherSuiteIndex", 0)),
                row("class twice in one suite", VALID.replace("[\"ej4.BasicTest\"]", "[\"ej4.BasicTest\", \"ej4.BasicTest\"]"),
                        "suites[0].select.classes", GradingRule.DUPLICATE_ENTRY, Map.of()),
                row("class in two suites", VALID.replace("ej4.EdgeTest", "ej4.BasicTest"),
                        "suites[1].select.classes", GradingRule.OVERLAP, Map.of("otherSuiteIndex", 0)),
                row("methods with two classes",
                        VALID.replace("[\"ej4.BasicTest\"]", "[\"ej4.BasicTest\", \"ej4.OtherTest\"], methods: [\"sums\"]"),
                        "suites[0].select.methods", GradingRule.METHODS_NEED_ONE_CLASS, Map.of()));
    }

    private static Arguments row(final String name, final String yaml, final String field,
                                 final GradingRule rule, final Map<String, Object> params) {
        return Arguments.of(name, yaml, new GradingIssue(field, rule, params));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("oneRulePerDraft")
    void reportsTheBrokenRuleOnItsField(final String name, final String yaml, final GradingIssue expected) {
        assertThat(GradingConfigChecker.check(yaml, policy).issues()).containsExactly(expected);
    }

    @Test
    void aValidDraftHasNoIssues() {
        assertThat(GradingConfigChecker.check(VALID, policy).issues()).isEmpty();
    }

    @Test
    void aSuiteNameOfExactly100CharactersIsValid() {
        final String yaml = VALID.replace("name: \"Casos basicos\"", "name: " + "n".repeat(100));

        assertThat(GradingConfigChecker.check(yaml, policy).issues()).isEmpty();
    }

    @Test
    void aSyntaxErrorGivesItsLineAndColumn() {
        final List<GradingIssue> issues = GradingConfigChecker.check("schemaVersion: 1\nsuites: [unclosed", policy).issues();

        assertThat(issues).singleElement().satisfies(issue -> {
            assertThat(issue.field()).isEqualTo("grading_config");
            assertThat(issue.rule()).isEqualTo(GradingRule.YAML_SYNTAX);
            assertThat(issue.params()).containsKeys("line", "column");
        });
    }

    @Test
    void aDraftOver256KiBIsOnlyTooLong() {
        final String oversized = VALID + "#" + "x".repeat(GradingConfig.MAX_YAML_BYTES);

        assertThat(GradingConfigChecker.check(oversized, policy).issues())
                .containsExactly(new GradingIssue("grading_config", GradingRule.TOO_LONG, Map.of("max", 262_144)));
    }

    @Test
    @DisplayName("three errors in different suites come back together, by suite index")
    void reportsSeveralErrorsAtOnce() {
        final String yaml = VALID.replace("scoring: proportional", "scoring: lenient")
                .replace("id: bordes", "id: \"bad id!\"")
                + """
                  - id: extra
                    name: "Extra"
                    points: -5
                    select: { classes: ["ej4.ExtraTest"] }
                    scoring: proportional
                """;

        assertThat(GradingConfigChecker.check(yaml, policy).issues())
                .extracting(GradingIssue::field, GradingIssue::rule)
                .containsExactly(
                        tuple("suites[0].scoring", GradingRule.UNKNOWN_SCORING),
                        tuple("suites[1].id", GradingRule.INVALID_FORMAT),
                        tuple("suites[2].points", GradingRule.NON_POSITIVE));
    }

    @Test
    void pointsSumIsSkippedWhenAPointsFieldIsInvalid() {
        final String yaml = VALID.replace("points: 40", "points: forty");

        assertThat(GradingConfigChecker.check(yaml, policy).issues())
                .containsExactly(new GradingIssue("suites[0].points", GradingRule.INVALID_FORMAT, Map.of()));
    }

    @Test
    void capsAt50ButCountsAll() {
        final String suites = IntStream.range(0, 60)
                .mapToObj(i -> "  - id: s" + i + "\n    name: \"S\"\n    points: 0\n"
                        + "    select: { classes: [\"ej4.T" + i + "\"] }\n    scoring: proportional\n")
                .collect(Collectors.joining());
        final GradingCheckReport report = GradingConfigChecker.check(
                "schemaVersion: 1\nprofile: java21-junit\nsuites:\n" + suites, policy);

        assertThat(report.errorCount()).isEqualTo(60);
        assertThat(report.firstIssues()).hasSize(GradingCheckReport.MAX_REPORTED_ISSUES)
                .first().extracting(GradingIssue::field).isEqualTo("suites[0].points");
    }

    @Test
    @DisplayName("over 100 suites skip the pairwise overlaps: the points already break a rule")
    void overHundredSuitesStillReportTheirOverlaps() {
        final String suites = IntStream.range(0, 101)
                .mapToObj(i -> "  - {id: s" + i + ", name: S, points: 1, select: {classes: [ej4.Same]}, scoring: proportional}\n")
                .collect(Collectors.joining());

        final GradingCheckReport report = GradingConfigChecker.check(
                "schemaVersion: 1\nprofile: java21-junit\nsuites:\n" + suites, policy);

        assertThat(report.errorCount()).isEqualTo(100);
        assertThat(report.issues()).filteredOn(issue -> issue.rule() == GradingRule.OVERLAP)
                .hasSize(100)
                .allSatisfy(issue -> assertThat(issue.params()).containsEntry("otherSuiteIndex", 0))
                .first().extracting(GradingIssue::field).isEqualTo("suites[1].select.classes");
    }

    @Test
    void overTheTotalCapSkipThePairwiseOverlaps() {
        final String suites = IntStream.range(0, 2_000)
                .mapToObj(i -> "  - {id: s" + i + ", name: S, points: 1, select: {classes: [ej4.Same]}, scoring: proportional}\n")
                .collect(Collectors.joining());

        final GradingCheckReport report = GradingConfigChecker.check(
                "schemaVersion: 1\nprofile: java21-junit\nsuites:\n" + suites, policy);

        assertThat(report.issues()).containsExactly(
                new GradingIssue("suites", GradingRule.TOO_LONG,
                        Map.of("max", 500, "actual", 2_000, "scope", "total_classes")));
    }

    @Test
    void missingIdKeepsTheSuiteIndex() {
        final String yaml = VALID.replace("  - id: bordes\n    name:", "  - name:");

        assertThat(GradingConfigChecker.check(yaml, policy).issues())
                .containsExactly(new GradingIssue("suites[1].id", GradingRule.REQUIRED, Map.of()));
    }

    @Test
    void neverEchoesTheValueSent() {
        final String yaml = VALID.replace("profile: java21-junit", "profile: SECRET-1")
                .replace("scoring: proportional", "scoring: SECRET-2\n    visibility: SECRET-3")
                .replace("ej4.EdgeTest", "SECRET 4")
                .replace("timeoutSec: 60", "timeoutSec: SECRET-5");

        final GradingCheckReport report = GradingConfigChecker.check(yaml, policy);

        assertThat(report.errorCount()).isEqualTo(5);
        assertThat(report.issues().toString()).doesNotContain("SECRET");
    }

    @Test
    void anUnspecifiedIssueLocatesTheSuiteOfTheException() {
        final GradingParseException cause = new InvalidGradingConfigurationException("bordes", "points", "x");

        assertThat(GradingConfigChecker.unspecified(VALID, cause).issues())
                .containsExactly(new GradingIssue("suites[1].points", GradingRule.UNSPECIFIED, Map.of()));
    }

    @Test
    void anUnspecifiedIssueWithoutFieldPointsAtTheWholeDraft() {
        final GradingParseException cause = new GradingParseException("broken");

        assertThat(GradingConfigChecker.unspecified(VALID, cause).issues())
                .containsExactly(new GradingIssue("grading_config", GradingRule.UNSPECIFIED, Map.of()));
    }

    // Six suites of 90 whole classes each: 540 classes, points adding up to 100.
    private static String manyClasses() {
        final StringBuilder yaml = new StringBuilder("schemaVersion: 1\nprofile: java21-junit\nsuites:\n");
        for (int s = 0; s < 6; s++) {
            final int suite = s;
            final String classes = IntStream.range(0, 90)
                    .mapToObj(c -> "\"ej4.S" + suite + "C" + c + "\"")
                    .collect(Collectors.joining(", "));
            yaml.append("  - id: s").append(s).append("\n    name: \"S\"\n    points: ")
                    .append(s == 0 ? 50 : 10).append("\n    select: { classes: [").append(classes)
                    .append("] }\n    scoring: proportional\n");
        }
        return yaml.toString();
    }
}
