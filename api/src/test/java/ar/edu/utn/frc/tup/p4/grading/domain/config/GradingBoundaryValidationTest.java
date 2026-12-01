package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Exact boundaries of what a teacher can write in grading.yml: limits, sizes, names, points
 * and the selectors that must not overlap. The java21-junit test profile allows 120 s and 1024 MB.
 */
class GradingBoundaryValidationTest {

    private static final int MAX_TIMEOUT = 120;
    private static final int MAX_MEMORY = 1024;

    private final GradingProfileLimitPolicy policy = GradingProfileFixtures.policy();
    private final GradingYamlParser parser = new GradingYamlParser(policy);

    // --- limits -----------------------------------------------------------------------------

    @Test
    @DisplayName("Limits exactly at the profile maximum, and the smallest ones the profile allows, are accepted")
    void limitsAtTheExactMaximumAndMinimumAreAccepted() {
        final GradingConfig atMax = parser.parse(yaml("limits: { timeoutSec: 120, memoryMb: 1024 }", oneSuite(100)));
        final GradingConfig atMin = parser.parse(yaml("limits: { timeoutSec: 1, memoryMb: 256 }", oneSuite(100)));

        assertThat(atMax.getLimits()).isEqualTo(new GradingLimits(MAX_TIMEOUT, MAX_MEMORY));
        assertThat(atMin.getLimits()).isEqualTo(new GradingLimits(1, 256));
        assertThatCode(() -> new GradingLimits(MAX_TIMEOUT, MAX_MEMORY).validate("java21-junit", policy))
                .doesNotThrowAnyException();
        assertThatCode(() -> new GradingLimits(1, 256).validate("java21-junit", policy)).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "[{index}] {0}: {1}")
    @CsvSource({"timeoutSec, 121, exceeds the profile maximum", "memoryMb, 1025, exceeds the profile maximum",
            "timeoutSec, 0, must be greater than 0", "memoryMb, 0, must be greater than 0",
            "timeoutSec, -1, must be greater than 0", "memoryMb, -1024, must be greater than 0"})
    @DisplayName("A limit one above the maximum, zero or negative is rejected on its own field, in the parser and in the model")
    void limitOutsideTheBoundsIsRejectedOnItsField(final String key, final int value, final String reason) {
        final String field = "limits." + key;

        assertThatThrownBy(() -> parser.parse(yaml("limits: { " + key + ": " + value + " }", oneSuite(100))))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getField()).isEqualTo(field);
                    assertThat(ex.getMessage()).contains(reason);
                });
        final GradingLimits limits = "timeoutSec".equals(key) ? new GradingLimits(value, null)
                : new GradingLimits(null, value);
        assertThatThrownBy(() -> limits.validate("java21-junit", policy))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getField()).isEqualTo(field);
                    assertThat(ex.getMessage()).contains(reason);
                });
    }

    // --- sizes of the selection -------------------------------------------------------------

    @Test
    @DisplayName("A suite may select exactly 100 classes, or exactly 100 methods of one class, but not one more")
    void selectionSizeLimitsAreExact() {
        assertThatCode(() -> new GradingSelect(names("p.C", 100)).validate("s")).doesNotThrowAnyException();
        assertThatCode(() -> new GradingSelect(List.of("p.C"), names("m", 100)).validate("s"))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> new GradingSelect(names("p.C", 101)).validate("s"))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getSuiteId()).isEqualTo("s");
                    assertThat(ex.getField()).isEqualTo("select.classes");
                    assertThat(ex.getMessage()).contains("limit exceeded").contains("101");
                });
        assertThatThrownBy(() -> new GradingSelect(List.of("p.C"), names("m", 101)).validate("s"))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getField()).isEqualTo("select.methods");
                    assertThat(ex.getMessage()).contains("limit exceeded").contains("101");
                });
    }

    @Test
    @DisplayName("A class or method name of 256 characters is accepted and one of 257 is rejected")
    void nameLengthLimitIsExact() {
        assertThatCode(() -> new GradingSelect(List.of("a".repeat(256))).validate("s")).doesNotThrowAnyException();
        assertThatCode(() -> new GradingSelect(List.of("p.C"), List.of("m".repeat(256))).validate("s"))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> new GradingSelect(List.of("a".repeat(257))).validate("s"))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class,
                        ex -> assertThat(ex.getField()).isEqualTo("select.classes"));
        assertThatThrownBy(() -> new GradingSelect(List.of("p.C"), List.of("m".repeat(257))).validate("s"))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class,
                        ex -> assertThat(ex.getField()).isEqualTo("select.methods"));
    }

    @Test
    @DisplayName("500 classes (or 500 methods) across the suites are accepted, the 501st is rejected on 'suites'")
    void totalSelectionLimitsAreExact() {
        assertThatCode(() -> parser.parse(yaml("", classSuites(5)))).doesNotThrowAnyException();
        assertThatCode(() -> parser.parse(yaml("", methodSuites(5)))).doesNotThrowAnyException();

        assertThatThrownBy(() -> parser.parse(yaml("", classSuites(6))))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getField()).isEqualTo("suites");
                    assertThat(ex.getMessage()).contains("limit exceeded").contains("501 classes");
                });
        assertThatThrownBy(() -> parser.parse(yaml("", methodSuites(6))))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getField()).isEqualTo("suites");
                    assertThat(ex.getMessage()).contains("limit exceeded").contains("501 methods");
                });
    }

    // --- names ------------------------------------------------------------------------------

    @ParameterizedTest(name = "[{index}] class \"{0}\"")
    @ValueSource(strings = {"p.A.", "p..A", ".p.A", "p.1A", "p.class", "p.A-B", "p.A​", "p.A B"})
    @DisplayName("A class name that is not a Java binary name is rejected on select.classes")
    void invalidClassNameIsRejected(final String name) {
        assertThatThrownBy(() -> new GradingSelect(List.of(name)).validate("s"))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getField()).isEqualTo("select.classes");
                    assertThat(ex.getMessage()).contains("invalid class name");
                });
    }

    @ParameterizedTest(name = "[{index}] method \"{0}\"")
    @ValueSource(strings = {"int", "1st", "a.b", "a-b", "a​", "a b"})
    @DisplayName("A method name that is not a Java identifier is rejected on select.methods")
    void invalidMethodNameIsRejected(final String name) {
        assertThatThrownBy(() -> new GradingSelect(List.of("p.C"), List.of(name)).validate("s"))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getField()).isEqualTo("select.methods");
                    assertThat(ex.getMessage()).contains("invalid method name");
                });
    }

    @Test
    @DisplayName("Nested classes, underscores, dollars and non-ASCII letters are valid names")
    void legitimateNamesAreAccepted() {
        assertThatCode(() -> new GradingSelect(List.of("p.Outer$Inner", "p.Test_1", "p.Ñandu"),
                null).validate("s")).doesNotThrowAnyException();
        assertThatCode(() -> new GradingSelect(List.of("p.C"), List.of("_x", "$y", "café")).validate("s"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("A suite id of 64 characters is accepted, 65 or a trailing dot is rejected on 'id'")
    void suiteIdBoundaries() {
        assertThatCode(() -> parser.parse(yaml("", oneSuite("a".repeat(64), 100)))).doesNotThrowAnyException();

        for (final String bad : List.of("a".repeat(65), "ends.", "-starts", "has space")) {
            assertThatThrownBy(() -> parser.parse(yaml("", oneSuite(bad, 100))))
                    .as(bad)
                    .isInstanceOfSatisfying(InvalidGradingConfigurationException.class,
                            ex -> assertThat(ex.getField()).isEqualTo("id"));
        }
    }

    // --- points -----------------------------------------------------------------------------

    @Test
    @DisplayName("Points are relative weights: totals of 99, 100 and 101 are all accepted (#722)")
    void pointsSumNeedsNotBeOneHundred() {
        for (final int[] sum : new int[][] {{60, 40}, {60, 39}, {60, 41}}) {
            assertThatCode(() -> parser.parse(yaml("", twoSuites(sum[0], sum[1])))).doesNotThrowAnyException();
        }
    }

    @ParameterizedTest(name = "[{index}] points: {0}")
    @ValueSource(strings = {"0", "-1", "-100", "-10.5", ".nan", ".inf", "\"100\"", "true", "99999999999999999999"})
    @DisplayName("Points that are not positive numbers are rejected on the suite's 'points'")
    void invalidPointsAreRejected(final String points) {
        final String suites = oneSuite("a", 100).replace("points: 100", "points: " + points);

        assertThatThrownBy(() -> parser.parse(yaml("", suites)))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getSuiteId()).isEqualTo("a");
                    assertThat(ex.getField()).isEqualTo("points");
                });
    }

    // --- overlapping selectors --------------------------------------------------------------

    @Test
    @DisplayName("The same class spelled with padding in two entries of one suite is a local conflict")
    void paddedDuplicateClassInOneSuiteIsALocalConflict() {
        final GradingSuite suite = suite("s1", List.of(" p.B ", "p.B"), null);

        assertThatThrownBy(() -> GradingOverlapValidator.validate(List.of(suite)))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getSuiteId()).isEqualTo("s1");
                    assertThat(ex.getField()).isEqualTo("select.classes");
                    assertThat(ex.getMessage()).startsWith("local conflict");
                });
    }

    @Test
    @DisplayName("The same class in two suites is 'test in two suites' and names both suites")
    void sameClassInTwoSuitesNamesBothSuites() {
        final GradingSuite first = suite("s1", List.of("p.B"), null);
        final GradingSuite second = suite("s2", List.of(" p.B "), null);

        assertThatThrownBy(() -> GradingOverlapValidator.validate(List.of(first, second)))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getSuiteId()).isEqualTo("s2");
                    assertThat(ex.getMessage()).startsWith("test in two suites").contains("s1");
                });
    }

    @Test
    @DisplayName("The same method in two suites is rejected even when one spelling has padding")
    void sameMethodInTwoSuitesIsRejectedDespitePadding() {
        final GradingSuite first = suite("s1", List.of("p.B"), List.of("m"));
        final GradingSuite second = suite("s2", List.of("p.B"), List.of(" m "));

        assertThatThrownBy(() -> GradingOverlapValidator.validate(List.of(first, second)))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getSuiteId()).isEqualTo("s2");
                    assertThat(ex.getField()).isEqualTo("select.methods");
                    assertThat(ex.getMessage()).startsWith("test in two suites");
                });
    }

    @Test
    @DisplayName("Adjacent selectors that do not overlap are accepted: other methods, prefix-sharing and $-less names")
    void adjacentSelectorsAreAccepted() {
        final List<GradingSuite> suites = List.of(
                suite("s1", List.of("p.B"), List.of("m1")),
                suite("s2", List.of("p.B"), List.of("m2")),
                suite("s3", List.of("p.B2"), null),
                suite("s4", List.of("p.Bc$Inner"), null),
                suite("s5", List.of("q.B"), null));

        assertThatCode(() -> GradingOverlapValidator.validate(suites)).doesNotThrowAnyException();
    }

    // --- helpers ----------------------------------------------------------------------------

    private static GradingSuite suite(final String id, final List<String> classes, final List<String> methods) {
        return new GradingSuite(id, id, 10, new GradingSelect(classes, methods), ScoringMode.PROPORTIONAL);
    }

    private static List<String> names(final String prefix, final int count) {
        return IntStream.range(0, count).mapToObj(i -> prefix + i).toList();
    }

    private static String yaml(final String limits, final String suites) {
        return "schemaVersion: 1\nprofile: java21-junit\n" + limits + "\nsuites:\n" + suites;
    }

    private static String oneSuite(final int points) {
        return oneSuite("a", points);
    }

    private static String oneSuite(final String id, final int points) {
        return suiteBlock(id, points, "[p.A]", "");
    }

    private static String twoSuites(final int first, final int second) {
        return suiteBlock("a", first, "[p.A]", "") + suiteBlock("b", second, "[p.B]", "");
    }

    /** Suites with 100 distinct classes each; the last one of a 6-suite document is the 501st. */
    private static String classSuites(final int count) {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < count; i++) {
            final int points = i == count - 1 ? 100 - 16 * (count - 1) : 16;
            out.append(suiteBlock("s" + i, points, "[" + String.join(",", names("p.S" + i + "C", i < 5 ? 100 : 1)) + "]", ""));
        }
        return out.toString();
    }

    /** Suites with one class and 100 methods each; the sixth carries a single method (the 501st). */
    private static String methodSuites(final int count) {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < count; i++) {
            final int points = i == count - 1 ? 100 - 16 * (count - 1) : 16;
            out.append(suiteBlock("s" + i, points, "[p.S" + i + "]",
                    ", methods: [" + String.join(",", names("m", i < 5 ? 100 : 1)) + "]"));
        }
        return out.toString();
    }

    private static String suiteBlock(final String id, final int points, final String classes, final String extra) {
        return "  - id: \"" + id + "\"\n    name: N" + id.hashCode() + "\n    points: " + points
                + "\n    select: { classes: " + classes + extra + " }\n    scoring: proportional\n";
    }
}
