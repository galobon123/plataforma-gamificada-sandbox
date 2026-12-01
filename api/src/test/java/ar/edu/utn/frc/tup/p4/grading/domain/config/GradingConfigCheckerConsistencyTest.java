package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The parser and the validator reject a draft if and only if the checker
 * finds an issue, and the first issue is on the field of their exception
 * (HU-8.3-T3). Every invalid draft breaks one rule only.
 */
class GradingConfigCheckerConsistencyTest {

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

    private static final String BASIC_SELECT = "select: { classes: [\"ej4.BasicTest\"] }";

    private final GradingProfileLimitPolicy policy = GradingProfileFixtures.policy();

    private final GradingConfigParser parser = GradingProfileFixtures.parser(policy);

    static Stream<Arguments> drafts() {
        return Stream.of(
                Arguments.of("valid canonical", VALID),
                Arguments.of("valid without limits", VALID.replace("limits:\n  timeoutSec: 60\n  memoryMb: 512\n", "")),
                Arguments.of("valid with image", VALID.replace("profile: java21-junit\n",
                        "profile: java21-junit\nimage: runner@sha256:abc\n")),
                Arguments.of("valid with visibility", VALID.replace("scoring: proportional",
                        "scoring: proportional\n    visibility: score")),
                Arguments.of("valid with methods", select("{ classes: [\"ej4.BasicTest\"], methods: [\"sums\", \"subs\"] }")),
                Arguments.of("valid with empty methods", select("{ classes: [\"ej4.BasicTest\"], methods: [] }")),
                Arguments.of("valid with retiredIds", VALID + "retiredIds: [viejo, otro]\n"),
                Arguments.of("valid with empty retiredIds", VALID + "retiredIds: []\n"),
                Arguments.of("valid with null retiredIds", VALID + "retiredIds: null\n"),
                Arguments.of("valid with limits boundary 1", VALID.replace("timeoutSec: 60\n  memoryMb: 512", "timeoutSec: 1\n  memoryMb: 1")),
                Arguments.of("valid with limits at profile maximum", VALID.replace("timeoutSec: 60\n  memoryMb: 512", "timeoutSec: 120\n  memoryMb: 1024")),
                Arguments.of("yaml syntax error", "schemaVersion: 1\nsuites: [unclosed"),
                Arguments.of("document without content", "---\n"),
                Arguments.of("root is a list", "- a\n- b\n"),
                Arguments.of("duplicate root key", VALID + "profile: java21-junit\n"),
                Arguments.of("unknown root key", VALID + "extra: true\n"),
                Arguments.of("missing schemaVersion", VALID.replace("schemaVersion: 1\n", "")),
                Arguments.of("schemaVersion as text", VALID.replace("schemaVersion: 1", "schemaVersion: \"1\"")),
                Arguments.of("schemaVersion 2", VALID.replace("schemaVersion: 1", "schemaVersion: 2")),
                Arguments.of("missing profile", VALID.replace("profile: java21-junit\n", "")),
                Arguments.of("blank profile", VALID.replace("profile: java21-junit", "profile: \"\"")),
                Arguments.of("profile as a number", VALID.replace("profile: java21-junit", "profile: 5")),
                Arguments.of("unknown profile", VALID.replace("profile: java21-junit", "profile: cobol-85")),
                Arguments.of("image as a number", VALID.replace("profile: java21-junit\n", "profile: java21-junit\nimage: 5\n")),
                Arguments.of("limits as a number", VALID.replace("limits:\n  timeoutSec: 60\n  memoryMb: 512\n", "limits: 5\n")),
                Arguments.of("unknown limits key", VALID.replace("memoryMb: 512", "memoryMb: 512\n  cpu: 2")),
                Arguments.of("timeout of 0", VALID.replace("timeoutSec: 60", "timeoutSec: 0")),
                Arguments.of("timeout as text", VALID.replace("timeoutSec: 60", "timeoutSec: \"60\"")),
                Arguments.of("timeout as decimal", VALID.replace("timeoutSec: 60", "timeoutSec: 60.5")),
                Arguments.of("timeout negative", VALID.replace("timeoutSec: 60", "timeoutSec: -5")),
                Arguments.of("timeout over the profile cap", VALID.replace("timeoutSec: 60", "timeoutSec: 999")),
                Arguments.of("timeout of 121 over maximum", VALID.replace("timeoutSec: 60", "timeoutSec: 121")),
                Arguments.of("memory of 0", VALID.replace("memoryMb: 512", "memoryMb: 0")),
                Arguments.of("memory as text", VALID.replace("memoryMb: 512", "memoryMb: \"512\"")),
                Arguments.of("memory as decimal", VALID.replace("memoryMb: 512", "memoryMb: 512.5")),
                Arguments.of("memory negative", VALID.replace("memoryMb: 512", "memoryMb: -512")),
                Arguments.of("memory over the profile cap", VALID.replace("memoryMb: 512", "memoryMb: 99999")),
                Arguments.of("memory of 1025 over maximum", VALID.replace("memoryMb: 512", "memoryMb: 1025")),
                Arguments.of("retiredIds as text", VALID + "retiredIds: viejo\n"),
                Arguments.of("retiredIds with invalid format", VALID + "retiredIds: [\"bad id!\"]\n"),
                Arguments.of("retiredIds with null element", VALID + "retiredIds: [viejo, ~]\n"),
                Arguments.of("retiredIds duplicate entry", VALID + "retiredIds: [viejo, VIEJO]\n"),
                Arguments.of("retiredIds over 1000", VALID + "retiredIds: [" + names("r", 1001) + "]\n"),
                Arguments.of("suite uses retired id", VALID + "retiredIds: [basicos]\n"),
                Arguments.of("suite uses retired id uppercase", VALID + "retiredIds: [BASICOS]\n"),
                Arguments.of("missing suites", VALID.substring(0, VALID.indexOf("suites:"))),
                Arguments.of("no suites", "schemaVersion: 1\nprofile: java21-junit\nsuites: []\n"),
                Arguments.of("suites as text", "schemaVersion: 1\nprofile: java21-junit\nsuites: x\n"),
                Arguments.of("null suite", VALID.replace("suites:\n", "suites:\n  - ~\n")),
                Arguments.of("unknown suite key", VALID.replace("points: 40", "points: 40\n    weight: 2")),
                Arguments.of("missing id", VALID.replace("  - id: bordes\n    name:", "  - name:")),
                Arguments.of("invalid id", VALID.replace("id: bordes", "id: \"bad id!\"")),
                Arguments.of("id ending with a dot", VALID.replace("id: bordes", "id: bordes.")),
                Arguments.of("id over 64 characters", VALID.replace("id: bordes", "id: " + "b".repeat(65))),
                Arguments.of("duplicate id ignoring case", VALID.replace("id: bordes", "id: BASICOS")),
                Arguments.of("missing name", VALID.replace("    name: \"Casos borde\"\n", "")),
                Arguments.of("points of 0", VALID.replace("points: 40", "points: 0")),
                Arguments.of("points as text", VALID.replace("points: 40", "points: forty")),
                Arguments.of("missing points", VALID.replace("    points: 40\n", "")),
                Arguments.of("missing scoring", VALID.replace("    scoring: proportional\n", "")),
                Arguments.of("unknown scoring", VALID.replace("scoring: proportional", "scoring: lenient")),
                Arguments.of("unknown visibility", VALID.replace("scoring: proportional",
                        "scoring: proportional\n    visibility: hidden")),
                Arguments.of("missing select", VALID.replace("    " + BASIC_SELECT + "\n", "")),
                Arguments.of("select as text", select("all")),
                Arguments.of("unknown select key", select("{ classes: [\"ej4.BasicTest\"], tags: [\"x\"] }")),
                Arguments.of("empty classes", select("{ classes: [] }")),
                Arguments.of("classes as text", select("{ classes: \"ej4.BasicTest\" }")),
                Arguments.of("blank class", select("{ classes: [\"\"] }")),
                Arguments.of("invalid class name", select("{ classes: [\"1abc\"] }")),
                Arguments.of("class twice in one suite", select("{ classes: [\"ej4.BasicTest\", \"ej4.BasicTest\"] }")),
                Arguments.of("over 100 classes in one suite", select("{ classes: [" + names("ej4.C", 101) + "] }")),
                Arguments.of("methods as text", select("{ classes: [\"ej4.BasicTest\"], methods: \"sums\" }")),
                Arguments.of("invalid method name", select("{ classes: [\"ej4.BasicTest\"], methods: [\"1m\"] }")),
                Arguments.of("method twice in one suite", select("{ classes: [\"ej4.BasicTest\"], methods: [\"m\", \"m\"] }")),
                Arguments.of("methods with two classes",
                        select("{ classes: [\"ej4.BasicTest\", \"ej4.OtherTest\"], methods: [\"m\"] }")),
                Arguments.of("class in two suites", VALID.replace("ej4.EdgeTest", "ej4.BasicTest")),
                Arguments.of("nested class in another suite", VALID.replace("ej4.EdgeTest", "ej4.BasicTest$Inner")),
                Arguments.of("whole class over a method of another suite",
                        select("{ classes: [\"ej4.BasicTest\"], methods: [\"m\"] }").replace("ej4.EdgeTest", "ej4.BasicTest")),
                Arguments.of("nested class in the same suite",
                        select("{ classes: [\"ej4.BasicTest\", \"ej4.BasicTest$Inner\"] }")),
                Arguments.of("sum of 90", VALID.replace("points: 60", "points: 50")),
                Arguments.of("sum of 110", VALID.replace("points: 60", "points: 70")),
                Arguments.of("over 500 classes in total", manyClasses()),
                Arguments.of("valid with retiredIds", VALID + "retiredIds: [viejo, otro]\n"),
                Arguments.of("valid with null retiredIds", VALID + "retiredIds: null\n"),
                Arguments.of("retired suite id", VALID + "retiredIds: [basicos]\n"),
                Arguments.of("retired suite id uppercase", VALID + "retiredIds: [BASICOS]\n"),
                Arguments.of("retiredIds not a list", VALID + "retiredIds: viejo\n"),
                Arguments.of("retiredIds with duplicate", VALID + "retiredIds: [viejo, VIEJO]\n"),
                Arguments.of("retiredIds with null entry", VALID + "retiredIds: [viejo, null]\n"));
    }

    // The canonical draft with another select in its first suite.
    private static String select(final String yaml) {
        return VALID.replace(BASIC_SELECT, "select: " + yaml);
    }

    private static String names(final String prefix, final int count) {
        return IntStream.range(0, count).mapToObj(i -> "\"" + prefix + i + "\"").collect(Collectors.joining(", "));
    }

    // Six suites of 90 whole classes each: 540 classes, points adding up to 100.
    private static String manyClasses() {
        final StringBuilder yaml = new StringBuilder("schemaVersion: 1\nprofile: java21-junit\nsuites:\n");
        for (int s = 0; s < 6; s++) {
            yaml.append("  - id: s").append(s).append("\n    name: \"S\"\n    points: ")
                    .append(s == 0 ? 50 : 10).append("\n    select: { classes: [").append(names("ej4.S" + s + "C", 90))
                    .append("] }\n    scoring: proportional\n");
        }
        return yaml.toString();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("drafts")
    void theCheckerFindsAnIssueExactlyWhenTheValidatorRejects(final String name, final String yaml) {
        final GradingParseException rejection = rejectionOf(yaml);
        final List<GradingIssue> issues = GradingConfigChecker.check(yaml, policy).issues();

        if (rejection == null) {
            assertThat(issues).as("a valid draft has no issues").isEmpty();
            return;
        }
        assertThat(issues).as("the validator rejected it: %s", rejection.getMessage()).isNotEmpty();
        assertThat(issues.get(0).field())
                .as("first issue of %s against the field %s", name, rejection.getField())
                .matches(fieldPattern(yaml, rejection));
    }

    private GradingParseException rejectionOf(final String yaml) {
        try {
            GradingConfigValidator.validate(parser.validateAndParse(yaml), policy);
            return null;
        } catch (final GradingParseException ex) {
            return ex;
        }
    }

    // The exception names a field and, at most, its suite id: the issue must be
    // on that field, inside that suite when there is one. A field such as "cpu"
    // may sit under a parent ("limits.cpu"); "suites" may name one item.
    private static Pattern fieldPattern(final String yaml, final GradingParseException ex) {
        if (ex.getField() == null) {
            return Pattern.compile("grading_config");
        }
        final String located = GradingConfigChecker.unspecified(yaml, ex).issues().get(0).field();
        final String suite = located.substring(0, located.length() - ex.getField().length());
        final String field = Pattern.quote(ex.getField());
        return Pattern.compile(Pattern.quote(suite) + "(.+\\.)?" + field + "(\\[\\d+])?");
    }
}
