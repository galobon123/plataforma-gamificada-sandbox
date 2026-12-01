package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What {@link GradingBoundaryValidationTest} left open: the same selector rules seen from the draft
 * checker (which reports every issue instead of throwing), Java keywords as names, limits without a
 * catalog, and the null tolerance of the overlap validator.
 */
class GradingSelectorLeftoversTest {

    private final GradingProfileLimitPolicy policy = GradingProfileFixtures.policy();

    // --- selector rules as the draft checker reports them -----------------------------------

    @Test
    @DisplayName("Checker: exactly 100 methods in a suite are accepted and 101 are TOO_LONG on that suite's methods")
    void checkerMethodsPerSuiteBoundary() {
        assertThat(check(suite("a", 100, "classes: [p.A], methods: [" + names("m", 100) + "]"))).isEmpty();

        assertThat(check(suite("a", 100, "classes: [p.A], methods: [" + names("m", 101) + "]")))
                .containsExactly(new GradingIssue("suites[0].select.methods", GradingRule.TOO_LONG, Map.of("max", 100)));
    }

    @Test
    @DisplayName("Checker: exactly 100 classes in a suite are accepted and 101 are TOO_LONG on that suite's classes")
    void checkerClassesPerSuiteBoundary() {
        assertThat(check(suite("a", 100, "classes: [" + names("p.C", 100) + "]"))).isEmpty();

        assertThat(check(suite("a", 100, "classes: [" + names("p.C", 101) + "]")))
                .containsExactly(new GradingIssue("suites[0].select.classes", GradingRule.TOO_LONG, Map.of("max", 100)));
    }

    @Test
    @DisplayName("Checker: 500 methods across suites are accepted and the 501st is TOO_LONG on 'suites' with the count")
    void checkerTotalMethodsBoundary() {
        assertThat(check(fiveMethodSuites(100, 20))).isEmpty();

        assertThat(check(fiveMethodSuites(100, 20) + methodSuite("extra", 1, 1)))
                .contains(new GradingIssue("suites", GradingRule.TOO_LONG,
                        Map.of("max", 500, "actual", 501, "scope", "total_methods")));
    }

    @Test
    @DisplayName("Checker: a name of 256 characters is valid and one of 257 is INVALID_FORMAT, for classes and methods")
    void checkerNameLengthBoundary() {
        assertThat(check(suite("a", 100, "classes: [" + "c".repeat(256) + "], methods: [" + "m".repeat(256) + "]")))
                .isEmpty();

        assertThat(check(suite("a", 100, "classes: [" + "c".repeat(257) + "]")))
                .containsExactly(new GradingIssue("suites[0].select.classes", GradingRule.INVALID_FORMAT, Map.of()));
        assertThat(check(suite("a", 100, "classes: [p.A], methods: [" + "m".repeat(257) + "]")))
                .containsExactly(new GradingIssue("suites[0].select.methods", GradingRule.INVALID_FORMAT, Map.of()));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"true", "null", "false", "goto", "const", "_", "enum", "assert"})
    @DisplayName("A reserved word or literal is not a method name, in the model and in the checker")
    void javaKeywordsAreNotMethodNames(final String word) {
        assertThatThrownBy(() -> new GradingSelect(List.of("p.A"), List.of(word)).validate("s"))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getField()).isEqualTo("select.methods");
                    assertThat(ex.getMessage()).contains("invalid method name");
                });
        assertThat(check(suite("a", 100, "classes: [p.A], methods: [\"" + word + "\"]")))
                .containsExactly(new GradingIssue("suites[0].select.methods", GradingRule.INVALID_FORMAT, Map.of()));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"p.null", "true.A", "p.true.A", "p._"})
    @DisplayName("A reserved word in any segment of a class name invalidates it")
    void javaKeywordsInAnyClassSegmentAreRejected(final String name) {
        assertThat(GradingSelect.isValidBinaryClassName(name)).isFalse();
        assertThat(check(suite("a", 100, "classes: [\"" + name + "\"]")))
                .containsExactly(new GradingIssue("suites[0].select.classes", GradingRule.INVALID_FORMAT, Map.of()));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"var", "record", "yield", "sealed", "permits", "when"})
    @DisplayName("Contextual keywords are legal Java identifiers and stay accepted as method names")
    void contextualKeywordsAreAccepted(final String word) {
        assertThat(GradingSelect.isValidJavaIdentifier(word)).isTrue();
        assertThat(check(suite("a", 100, "classes: [p.A], methods: [" + word + "]"))).isEmpty();
    }

    @Test
    @DisplayName("Checker: a blank class or method name is REQUIRED, not INVALID_FORMAT")
    void blankNamesAreRequiredNotInvalid() {
        assertThat(check(suite("a", 100, "classes: [\"  \"]")))
                .containsExactly(new GradingIssue("suites[0].select.classes", GradingRule.REQUIRED, Map.of()));
        assertThat(check(suite("a", 100, "classes: [p.A], methods: [\"\"]")))
                .containsExactly(new GradingIssue("suites[0].select.methods", GradingRule.REQUIRED, Map.of()));
    }

    @Test
    @DisplayName("Checker: points of -5 and 0 are NON_POSITIVE, and 1 is the smallest accepted")
    void checkerPointsLowerBound() {
        for (final String points : List.of("0", "-5")) {
            assertThat(check(suite("a", 100, "classes: [p.A]").replace("points: 100", "points: " + points)))
                    .as(points)
                    .contains(new GradingIssue("suites[0].points", GradingRule.NON_POSITIVE, Map.of("min", 1)));
        }
        assertThat(check(suite("a", 1, "classes: [p.A]") + suite("b", 99, "classes: [p.B]"))).isEmpty();
    }

    @Test
    @DisplayName("Checker: suite ids that differ only by case are duplicates, and the first spelling is the reference")
    void duplicateIdIgnoringCaseNamesTheFirstSuite() {
        assertThat(check(suite("Alpha", 50, "classes: [p.A]") + suite("beta", 25, "classes: [p.B]")
                + suite("ALPHA", 25, "classes: [p.C]")))
                .containsExactly(new GradingIssue("suites[2].id", GradingRule.DUPLICATE_ID, Map.of("otherSuiteIndex", 0)));
    }

    @Test
    @DisplayName("YAML octal 0144 and hex 0x64 evaluate to integer 100 points, accepted by parser and checker")
    void yamlOctalAndHexPointsEvaluateToHundred() {
        final GradingYamlParser parser = new GradingYamlParser(policy);
        final String octalYaml = "schemaVersion: 1\nprofile: java21-junit\nsuites:\n"
                + "  - id: \"s1\"\n    name: \"Suite 1\"\n    points: 0144\n"
                + "    select: { classes: [p.A] }\n    scoring: proportional\n";
        final String hexYaml = "schemaVersion: 1\nprofile: java21-junit\nsuites:\n"
                + "  - id: \"s1\"\n    name: \"Suite 1\"\n    points: 0x64\n"
                + "    select: { classes: [p.A] }\n    scoring: proportional\n";

        final GradingConfig octalConfig = parser.parse(octalYaml);
        assertThat(octalConfig.getSuites().getFirst().getPoints()).isEqualByComparingTo(BigDecimal.valueOf(100));
        assertThat(GradingConfigChecker.check(octalYaml, policy).issues()).isEmpty();

        final GradingConfig hexConfig = parser.parse(hexYaml);
        assertThat(hexConfig.getSuites().getFirst().getPoints()).isEqualByComparingTo(BigDecimal.valueOf(100));
        assertThat(GradingConfigChecker.check(hexYaml, policy).issues()).isEmpty();
    }

    @Test
    @DisplayName("Non-text suite id (e.g. id: 5) is rejected: parser requires String, checker reports INVALID_FORMAT")
    void nonTextSuiteIdIsRejected() {
        final GradingYamlParser parser = new GradingYamlParser(policy);
        final String intIdYaml = "schemaVersion: 1\nprofile: java21-junit\nsuites:\n"
                + "  - id: 5\n    name: \"Suite 1\"\n    points: 100\n"
                + "    select: { classes: [p.A] }\n    scoring: proportional\n";

        assertThatThrownBy(() -> parser.parse(intIdYaml))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getField()).isEqualTo("id");
                    assertThat(ex.getMessage()).contains("field 'id' is required");
                });

        assertThat(GradingConfigChecker.check(intIdYaml, policy).issues())
                .containsExactly(new GradingIssue("suites[0].id", GradingRule.INVALID_FORMAT, Map.of()));
    }

    // --- GradingLimits without a catalog ----------------------------------------------------

    @Test
    @DisplayName("Limits with no profile or no policy are checked only for being positive, with no upper cap")
    void limitsWithoutCatalogHaveNoUpperCap() {
        final GradingLimits huge = new GradingLimits(Integer.MAX_VALUE, Integer.MAX_VALUE);

        assertThatCode(huge::validate).doesNotThrowAnyException();
        assertThatCode(() -> huge.validate(null, policy)).doesNotThrowAnyException();
        assertThatCode(() -> huge.validate("java21-junit", null)).doesNotThrowAnyException();
        assertThatThrownBy(() -> huge.validate("java21-junit", policy))
                .isInstanceOf(InvalidGradingConfigurationException.class);
    }

    @Test
    @DisplayName("Limits that are absent are accepted, even against a profile; only a present one is checked")
    void absentLimitsAreAccepted() {
        assertThatCode(() -> new GradingLimits().validate("java21-junit", policy)).doesNotThrowAnyException();
        assertThatCode(() -> new GradingLimits(60, null).validate("java21-junit", policy)).doesNotThrowAnyException();
        assertThatCode(() -> new GradingLimits(null, 512).validate("java21-junit", policy)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("A non-positive limit is rejected without a catalog too, on its own field")
    void nonPositiveLimitIsRejectedWithoutCatalog() {
        assertThatThrownBy(() -> new GradingLimits(0, 100).validate())
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class,
                        ex -> assertThat(ex.getField()).isEqualTo("limits.timeoutSec"));
        assertThatThrownBy(() -> new GradingLimits(10, -1).validate())
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class,
                        ex -> assertThat(ex.getField()).isEqualTo("limits.memoryMb"));
    }

    @Test
    @DisplayName("When both limits are wrong, the timeout is the one reported")
    void timeoutIsReportedBeforeMemory() {
        assertThatThrownBy(() -> new GradingLimits(121, 1025).validate("java21-junit", policy))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class,
                        ex -> assertThat(ex.getField()).isEqualTo("limits.timeoutSec"));
    }

    @Test
    @DisplayName("An unknown profile makes the limits check fail as an unsupported profile, not as a limit error")
    void unknownProfileFailsAsUnsupportedProfile() {
        assertThatThrownBy(() -> new GradingLimits(10, 10).validate("cobol-85", policy))
                .isInstanceOf(UnsupportedProfileException.class);
    }

    // --- GradingOverlapValidator null tolerance ---------------------------------------------

    @Test
    @DisplayName("Null list, null suite, null select and null classes are skipped, not a NullPointerException")
    void overlapValidatorSkipsIncompleteSuites() {
        final List<GradingSuite> suites = new java.util.ArrayList<>();
        suites.add(null);
        suites.add(new GradingSuite("n", "n", 10, null, ScoringMode.PROPORTIONAL));
        suites.add(new GradingSuite("ok", "ok", 10, new GradingSelect(List.of("p.A")), ScoringMode.PROPORTIONAL));

        assertThatCode(() -> GradingOverlapValidator.validate(null)).doesNotThrowAnyException();
        assertThatCode(() -> GradingOverlapValidator.validate(suites)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Blank classes and blank methods are skipped, so two blanks never collide")
    void overlapValidatorIgnoresBlankEntries() {
        final GradingSuite first = new GradingSuite("s1", "s1", 10,
                new GradingSelect(java.util.Arrays.asList("p.A", " ", ""), null), ScoringMode.PROPORTIONAL);
        final GradingSuite second = new GradingSuite("s2", "s2", 10,
                new GradingSelect(List.of("p.B"), java.util.Arrays.asList("m", " ", "")), ScoringMode.PROPORTIONAL);
        final GradingSuite third = new GradingSuite("s3", "s3", 10,
                new GradingSelect(java.util.Arrays.asList(" ", ""), null), ScoringMode.PROPORTIONAL);

        assertThatCode(() -> GradingOverlapValidator.validate(List.of(first, second, third)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("A method repeated in the same suite is a local conflict naming the suite and the method")
    void duplicatedMethodInOneSuiteIsALocalConflict() {
        final GradingSuite suite = new GradingSuite("s1", "Basics", 10,
                new GradingSelect(List.of("p.A"), List.of("m", " m ")), ScoringMode.PROPORTIONAL);

        assertThatThrownBy(() -> GradingOverlapValidator.validate(List.of(suite)))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getSuiteId()).isEqualTo("s1");
                    assertThat(ex.getField()).isEqualTo("select.methods");
                    assertThat(ex.getMessage()).startsWith("local conflict")
                            .contains("s1 ('Basics')").contains("method 'm'");
                });
    }

    @Test
    @DisplayName("A whole class conflicts with a method of the same class in another suite, in either order")
    void wholeClassAndMethodOfTheSameClassConflictInEitherOrder() {
        final GradingSuite whole = new GradingSuite("w", "w", 10, new GradingSelect(List.of("p.A")),
                ScoringMode.PROPORTIONAL);
        final GradingSuite part = new GradingSuite("m", "m", 10, new GradingSelect(List.of("p.A"), List.of("x")),
                ScoringMode.PROPORTIONAL);

        for (final List<GradingSuite> order : List.of(List.of(whole, part), List.of(part, whole))) {
            assertThatThrownBy(() -> GradingOverlapValidator.validate(order))
                    .isInstanceOfSatisfying(InvalidGradingConfigurationException.class,
                            ex -> assertThat(ex.getMessage()).startsWith("test in two suites"));
        }
    }

    // --- helpers ----------------------------------------------------------------------------

    private List<GradingIssue> check(final String suites) {
        return GradingConfigChecker.check("schemaVersion: 1\nprofile: java21-junit\nsuites:\n" + suites, policy)
                .issues();
    }

    private static String suite(final String id, final int points, final String select) {
        return "  - id: \"" + id + "\"\n    name: \"N " + id + "\"\n    points: " + points
                + "\n    select: { " + select + " }\n    scoring: proportional\n";
    }

    private static String methodSuite(final String id, final int points, final int methods) {
        return suite(id, points, "classes: [p." + id + "], methods: [" + names("m", methods) + "]");
    }

    /** Five suites of the given number of methods and points each. */
    private static String fiveMethodSuites(final int methods, final int points) {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            out.append(methodSuite("s" + i, points, methods));
        }
        return out.toString();
    }

    private static String names(final String prefix, final int count) {
        return String.join(",", IntStream.range(0, count).mapToObj(i -> prefix + i).toList());
    }
}
