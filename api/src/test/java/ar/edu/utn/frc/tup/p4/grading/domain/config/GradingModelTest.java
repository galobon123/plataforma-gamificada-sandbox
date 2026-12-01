package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GradingModelTest {

    @Test
    @DisplayName("ScoringMode values and validation")
    void testScoringMode() {
        assertThat(ScoringMode.PROPORTIONAL.getValue()).isEqualTo("proportional");
        assertThat(ScoringMode.ALL_OR_NOTHING.getValue()).isEqualTo("all_or_nothing");

        assertThat(ScoringMode.fromValue("proportional")).isEqualTo(ScoringMode.PROPORTIONAL);
        assertThat(ScoringMode.fromValue("all_or_nothing")).isEqualTo(ScoringMode.ALL_OR_NOTHING);

        assertThat(ScoringMode.isValid("proportional")).isTrue();
        assertThat(ScoringMode.isValid("all_or_nothing")).isTrue();
        assertThat(ScoringMode.isValid("PROPORTIONAL")).isFalse();
        assertThat(ScoringMode.isValid("ALL_OR_NOTHING")).isFalse();
        assertThat(ScoringMode.isValid("  proportional  ")).isFalse();
        assertThat(ScoringMode.isValid("unknown")).isFalse();
        assertThat(ScoringMode.isValid(null)).isFalse();

        assertThatThrownBy(() -> ScoringMode.fromValue("PROPORTIONAL"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported scoring mode: 'PROPORTIONAL'");

        assertThatThrownBy(() -> ScoringMode.fromValue("  proportional  "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported scoring mode: '  proportional  '");

        assertThatThrownBy(() -> ScoringMode.fromValue(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be null");

        assertThatThrownBy(() -> ScoringMode.fromValue("invalid"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported scoring mode: 'invalid'");
    }

    @Test
    @DisplayName("GradingProfileLimitPolicy strict profile validation and registered limits")
    void testGradingProfileLimitPolicy() {
        final GradingProfileLimitPolicy policy = GradingProfileFixtures.policy();
        assertThat(policy.isSupported("java21-junit")).isTrue();
        assertThat(policy.isSupported("unknown-profile")).isFalse();
        assertThat(policy.isSupported(null)).isFalse();
        assertThat(policy.isSupported("   ")).isFalse();

        assertThat(policy.getMaxTimeoutSec("java21-junit")).isEqualTo(120);
        assertThat(policy.getMaxMemoryMb("java21-junit")).isEqualTo(1024);

        assertThatThrownBy(() -> policy.getMaxTimeoutSec("unknown-profile"))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> {
                    final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                    assertThat(e.getField()).isEqualTo("profile");
                    assertThat(e.getMessage()).contains("unsupported profile").contains("unknown-profile");
                });

        assertThatThrownBy(() -> policy.getMaxMemoryMb("unknown-profile"))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> {
                    final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                    assertThat(e.getField()).isEqualTo("profile");
                    assertThat(e.getMessage()).contains("unsupported profile").contains("unknown-profile");
                });

        assertThatThrownBy(() -> policy.validateProfile("unknown-profile"))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> {
                    final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                    assertThat(e.getField()).isEqualTo("profile");
                    assertThat(e.getMessage()).contains("unsupported profile").contains("unknown-profile");
                });

        assertThatThrownBy(() -> policy.validateProfile(null))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> {
                    final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                    assertThat(e.getField()).isEqualTo("profile");
                    assertThat(e.getMessage()).contains("unsupported profile").contains("empty");
                });

        assertThat(policy.getSupportedProfiles()).containsExactly("java21-junit");
    }

    @Test
    @DisplayName("GradingLimits getters, equals, hashCode and toString")
    void testGradingLimits() {
        final GradingLimits limits1 = new GradingLimits(120, 1024);
        final GradingLimits limits2 = new GradingLimits(120, 1024);

        assertThat(limits1.timeoutSec()).isEqualTo(120);
        assertThat(limits1.memoryMb()).isEqualTo(1024);
        assertThat(limits1.getTimeoutSec()).isEqualTo(120);
        assertThat(limits1.getMemoryMb()).isEqualTo(1024);
        assertThat(limits1).isEqualTo(limits2);
        assertThat(limits1.hashCode()).isEqualTo(limits2.hashCode());
        assertThat(limits1.toString()).contains("timeoutSec=120", "memoryMb=1024");

        final GradingLimits limits3 = new GradingLimits(60, 512);
        assertThat(limits1).isNotEqualTo(limits3);
        assertThat(limits1).isNotEqualTo(null);
        assertThat(limits1).isNotEqualTo("other");
    }

    @Test
    @DisplayName("GradingSelect getters, equals, hashCode, toString and immutability")
    void testGradingSelect() {
        final GradingSelect select1 = new GradingSelect(List.of("Test1"), List.of("m1", "m2"));
        final GradingSelect select2 = new GradingSelect(List.of("Test1"), List.of("m1", "m2"));

        assertThat(select1.getClasses()).containsExactly("Test1");
        assertThat(select1.getMethods()).containsExactly("m1", "m2");
        assertThat(select1.getSyntax()).isEqualTo(SelectorSyntax.JAVA);
        assertThat(new GradingSelect(List.of("f.test.js"), null, SelectorSyntax.VITEST).getSyntax())
                .isEqualTo(SelectorSyntax.VITEST);
        assertThat(select1).isEqualTo(select2);
        assertThat(select1.hashCode()).isEqualTo(select2.hashCode());
        assertThat(select1.toString()).contains("Test1", "m1", "m2");

        final GradingSelect select3 = new GradingSelect(List.of("Test2"));
        assertThat(select1).isNotEqualTo(select3);
        assertThat(select1).isNotEqualTo(null);
        assertThat(select1).isNotEqualTo("other");

        final GradingSelect selectNulls = new GradingSelect(null, null);
        assertThat(selectNulls.getClasses()).isEmpty();
        assertThat(selectNulls.getMethods()).isNull();

        assertThatThrownBy(() -> select1.getClasses().add("Test3"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> select1.getMethods().add("m3"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("GradingSuite getters, equals, hashCode and toString")
    void testGradingSuite() {
        final GradingSelect select = new GradingSelect(List.of("TestClass"));
        final GradingSuite suite1 = new GradingSuite("s1", "Suite 1", 50, select, ScoringMode.PROPORTIONAL);
        final GradingSuite suite2 = new GradingSuite("s1", "Suite 1", 50, select, "proportional");

        assertThat(suite1.getId()).isEqualTo("s1");
        assertThat(suite1.getName()).isEqualTo("Suite 1");
        assertThat(suite1.getPoints()).isEqualByComparingTo(BigDecimal.valueOf(50));
        assertThat(suite1.getSelect()).isEqualTo(select);
        assertThat(suite1.getScoring()).isEqualTo(ScoringMode.PROPORTIONAL);
        assertThat(suite1.getScoringMode()).isEqualTo(ScoringMode.PROPORTIONAL);

        assertThat(suite1).isEqualTo(suite2);
        assertThat(suite1.hashCode()).isEqualTo(suite2.hashCode());
        assertThat(suite1.toString()).contains("s1", "Suite 1", "50", "PROPORTIONAL");

        final GradingSuite suite3 = new GradingSuite("s2", "Suite 2", 100, select, ScoringMode.ALL_OR_NOTHING);
        assertThat(suite1).isNotEqualTo(suite3);
        assertThat(suite1).isNotEqualTo(null);
        assertThat(suite1).isNotEqualTo("other");
    }

    @Test
    @DisplayName("GradingSuite visibility defaults to TESTS and is included in equals, hashCode and toString")
    void testGradingSuiteVisibility() {
        final GradingSelect select = new GradingSelect(List.of("TestClass"));
        final GradingSuite defaultSuite = new GradingSuite("s1", "Suite 1", 50, select, ScoringMode.PROPORTIONAL);
        assertThat(defaultSuite.getVisibility()).isEqualTo(SuiteVisibility.TESTS);

        final GradingSuite explicitTests = new GradingSuite("s1", "Suite 1", 50, select,
                ScoringMode.PROPORTIONAL, SuiteVisibility.TESTS);
        final GradingSuite statusSuite = new GradingSuite("s1", "Suite 1", 50, select,
                ScoringMode.PROPORTIONAL, SuiteVisibility.STATUS);
        final GradingSuite scoreSuite = new GradingSuite("s1", "Suite 1", 50, select,
                ScoringMode.PROPORTIONAL, SuiteVisibility.SCORE);

        assertThat(defaultSuite).isEqualTo(explicitTests);
        assertThat(defaultSuite.hashCode()).isEqualTo(explicitTests.hashCode());
        assertThat(defaultSuite).isNotEqualTo(statusSuite);
        assertThat(statusSuite).isNotEqualTo(scoreSuite);

        assertThat(defaultSuite.toString()).contains("visibility=TESTS");
        assertThat(statusSuite.toString()).contains("visibility=STATUS");
        assertThat(scoreSuite.toString()).contains("visibility=SCORE");
    }

    @Test
    @DisplayName("GradingConfig getters, equals, hashCode, toString and immutability")
    void testGradingConfig() {
        final GradingLimits limits = new GradingLimits(60, 512);
        final GradingSuite suite = new GradingSuite("s1", "S1", 100,
                new GradingSelect(List.of("C")), ScoringMode.PROPORTIONAL);
        final GradingConfig config1 = new GradingConfig(1, "java21-junit", "img:1", limits, List.of(suite));
        final GradingConfig config2 = new GradingConfig(1, "java21-junit", "img:1", limits, List.of(suite));

        assertThat(config1.getSchemaVersion()).isEqualTo(1);
        assertThat(config1.getProfile()).isEqualTo("java21-junit");
        assertThat(config1.getImage()).isEqualTo("img:1");
        assertThat(config1.getLimits()).isEqualTo(limits);
        assertThat(config1.getSuites()).containsExactly(suite);
        assertThat(config1.getRetiredIds()).isEmpty();

        final GradingConfig configWithRetired = new GradingConfig(1, "java21-junit", "img:1", limits,
                List.of(suite), List.of("old1", "old2"));
        assertThat(configWithRetired.getRetiredIds()).containsExactly("old1", "old2");
        assertThat(config1).isNotEqualTo(configWithRetired);
        assertThat(config1.hashCode()).isNotEqualTo(configWithRetired.hashCode());
        assertThat(configWithRetired.toString()).contains("old1", "old2");

        assertThatThrownBy(() -> configWithRetired.getRetiredIds().add("extra"))
                .isInstanceOf(UnsupportedOperationException.class);

        final GradingConfig configNullRetired = new GradingConfig(1, "p", "i", null, null, null);
        assertThat(configNullRetired.getRetiredIds()).isEmpty();

        assertThat(config1).isEqualTo(config2);
        assertThat(config1.hashCode()).isEqualTo(config2.hashCode());
        assertThat(config1.toString()).contains("schemaVersion=1", "java21-junit", "img:1");

        final GradingConfig config3 = new GradingConfig(1, "java21-junit", "img:2", limits, List.of(suite));
        assertThat(config1).isNotEqualTo(config3);
        assertThat(config1).isNotEqualTo(null);
        assertThat(config1).isNotEqualTo("other");

        final GradingConfig configNullSuites = new GradingConfig(1, "p", "i", null, null);
        assertThat(configNullSuites.getSuites()).isEmpty();

        assertThatThrownBy(() -> config1.getSuites().add(suite))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("GradingParseException preserves cause, suiteId and field")
    void testGradingParseException() {
        final RuntimeException cause = new RuntimeException("root cause");
        final GradingParseException ex = new GradingParseException("parse error", cause);

        assertThat(ex.getMessage()).isEqualTo("parse error");
        assertThat(ex.getCause()).isSameAs(cause);
        assertThat(ex.getSuiteId()).isNull();
        assertThat(ex.getSuite()).isNull();
        assertThat(ex.getField()).isNull();

        final GradingParseException exWithDetails = new GradingParseException("s1", "points", "points error");
        assertThat(exWithDetails.getMessage()).isEqualTo("points error");
        assertThat(exWithDetails.getSuiteId()).isEqualTo("s1");
        assertThat(exWithDetails.getSuite()).isEqualTo("s1");
        assertThat(exWithDetails.getField()).isEqualTo("points");
        assertThat(exWithDetails.getCause()).isNull();

        final GradingParseException exWithAll = new GradingParseException("s2", "select.classes", "select error", cause);
        assertThat(exWithAll.getMessage()).isEqualTo("select error");
        assertThat(exWithAll.getSuiteId()).isEqualTo("s2");
        assertThat(exWithAll.getSuite()).isEqualTo("s2");
        assertThat(exWithAll.getField()).isEqualTo("select.classes");
        assertThat(exWithAll.getCause()).isSameAs(cause);
    }

    @Test
    @DisplayName("InvalidGradingConfigurationException preserves suiteId, field, cause and hierarchy")
    void testInvalidGradingConfigurationException() {
        final RuntimeException cause = new RuntimeException("root cause");
        final InvalidGradingConfigurationException exSimple =
                new InvalidGradingConfigurationException("validation error");
        assertThat(exSimple).isInstanceOf(GradingParseException.class);
        assertThat(exSimple.getMessage()).isEqualTo("validation error");
        assertThat(exSimple.getSuiteId()).isNull();
        assertThat(exSimple.getField()).isNull();

        final InvalidGradingConfigurationException exField =
                new InvalidGradingConfigurationException("schemaVersion", "unsupported version");
        assertThat(exField.getField()).isEqualTo("schemaVersion");
        assertThat(exField.getSuiteId()).isNull();

        final InvalidGradingConfigurationException exFull =
                new InvalidGradingConfigurationException("s1", "points", "points > 0", cause);
        assertThat(exFull.getSuiteId()).isEqualTo("s1");
        assertThat(exFull.getSuite()).isEqualTo("s1");
        assertThat(exFull.getField()).isEqualTo("points");
        assertThat(exFull.getCause()).isSameAs(cause);
    }

    @Test
    @DisplayName("GradingSuite validates suite id format, length and characters")
    void testGradingSuiteIdValidation() {
        final GradingSelect select = new GradingSelect(List.of("TestClass"));

        // Valid IDs
        for (final String validId : List.of("s1", "basicos", "suite-1", "suite_test.1", "A1-._B", "x".repeat(64))) {
            final GradingSuite suite = new GradingSuite(validId, "Valid Suite", 10, select, ScoringMode.PROPORTIONAL);
            suite.validate(0);
        }

        // Blank or null IDs
        for (final String missingId : new String[]{null, "", "   "}) {
            final GradingSuite suite = new GradingSuite(missingId, "Suite", 10, select, ScoringMode.PROPORTIONAL);
            assertThatThrownBy(() -> suite.validate(0))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getField()).isEqualTo("id");
                        assertThat(ex.getMessage()).contains("field 'id' is required");
                    });
        }

        // Invalid IDs violating runner constraints
        final List<String> invalidIds = List.of(
                "x".repeat(65),
                "Tests básicos",
                "a b",
                "../x",
                "a/b",
                "café",
                ".",
                "..",
                ".hidden",
                "-x",
                "_s",
                "a."
        );
        for (final String invalidId : invalidIds) {
            final GradingSuite suite = new GradingSuite(invalidId, "Suite", 10, select, ScoringMode.PROPORTIONAL);
            assertThatThrownBy(() -> suite.validate(0))
                    .as("Expected id '%s' to fail validation", invalidId)
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getField()).isEqualTo("id");
                        assertThat(ex.getSuiteId()).isEqualTo(invalidId);
                        assertThat(ex.getMessage()).contains("invalid identifier");
                    });
        }
    }

    @Test
    @DisplayName("GradingConfigValidator rejects duplicate suite ids case-insensitively")
    void testGradingConfigDuplicateSuiteIdCaseInsensitive() {
        final GradingSelect select = new GradingSelect(List.of("TestClass"));
        final GradingSuite s1 = new GradingSuite("Basicos", "Suite 1", 10, select, ScoringMode.PROPORTIONAL);
        final GradingSuite s2 = new GradingSuite("basicos", "Suite 2", 10, select, ScoringMode.PROPORTIONAL);
        final GradingConfig config = new GradingConfig(1, "java21-junit", "img:1", null, List.of(s1, s2));

        assertThatThrownBy(() -> GradingConfigValidator.validate(config, GradingProfileFixtures.policy()))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(thrown -> {
                    final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                    assertThat(ex.getField()).isEqualTo("id");
                    assertThat(ex.getSuiteId()).isEqualTo("basicos");
                    assertThat(ex.getMessage()).contains("duplicate suite");
                });
    }

    @Test
    @DisplayName("GradingSelect validates binary class names and method identifiers matching runner rules")
    void testGradingSelectClassAndMethodValidation() {
        // Valid classes and methods
        for (final String validClass : List.of("BasicTest", "ej4.BasicTest", "com.pkg.Test1", "fixture.Outer$Inner", "ñandú.Cálculo")) {
            final GradingSelect select = new GradingSelect(List.of(validClass));
            select.validate("s1", "Suite");
        }

        final GradingSelect validWithMethods = new GradingSelect(List.of("ej4.BasicTest"), List.of("m1", "calcularÁrea"));
        validWithMethods.validate("s1", "Suite");

        // Invalid class names
        final List<String> invalidClasses = List.of(
                "a/b/C",
                "a..B",
                ".A",
                "A.",
                "1A",
                "a.B c",
                "a.B;",
                "../Evil",
                "a." + "B".repeat(260),
                "com.foo².Test",
                "test½",
                "a.B①",
                "default",
                "void.Test"
        );
        for (final String invalidClass : invalidClasses) {
            final GradingSelect select = new GradingSelect(List.of(invalidClass));
            assertThatThrownBy(() -> select.validate("s1", "Suite"))
                    .as("Expected class '%s' to be invalid", invalidClass)
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getField()).isEqualTo("select.classes");
                        assertThat(ex.getSuiteId()).isEqualTo("s1");
                        assertThat(ex.getMessage()).contains("invalid class name");
                    });
        }

        // Invalid method names
        final List<String> invalidMethods = List.of(
                "a b",
                "a.b",
                "1m",
                "test½",
                "m²",
                "for",
                "x".repeat(260)
        );
        for (final String invalidMethod : invalidMethods) {
            final GradingSelect select = new GradingSelect(List.of("ej4.BasicTest"), List.of(invalidMethod));
            assertThatThrownBy(() -> select.validate("s1", "Suite"))
                    .as("Expected method '%s' to be invalid", invalidMethod)
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getField()).isEqualTo("select.methods");
                        assertThat(ex.getSuiteId()).isEqualTo("s1");
                        assertThat(ex.getMessage()).contains("invalid method name");
                    });
        }
    }

    @Test
    @DisplayName("GradingSelect rejects methods when multiple classes are selected")
    void testGradingSelectMethodsRequiresSingleClass() {
        // Multiple classes WITHOUT methods is valid
        final GradingSelect multipleWithoutMethods = new GradingSelect(List.of("ClassA", "ClassB"), null);
        multipleWithoutMethods.validate("s1", "Suite");

        final GradingSelect multipleWithEmptyMethods = new GradingSelect(List.of("ClassA", "ClassB"), List.of());
        multipleWithEmptyMethods.validate("s1", "Suite");

        // Multiple classes WITH methods must be rejected
        final GradingSelect multipleWithMethods = new GradingSelect(List.of("ClassA", "ClassB"), List.of("m1"));
        assertThatThrownBy(() -> multipleWithMethods.validate("s1", "Suite"))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(thrown -> {
                    final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                    assertThat(ex.getField()).isEqualTo("select.methods");
                    assertThat(ex.getSuiteId()).isEqualTo("s1");
                    assertThat(ex.getMessage())
                            .contains("can only be used when exactly one class is specified")
                            .contains("2");
                });
    }

    @Test
    @DisplayName("GradingSelect rejects more than 100 classes per suite")
    void testGradingSelectRejectsTooManyClasses() {
        final List<String> classes = java.util.stream.IntStream.rangeClosed(1, 101)
                .mapToObj(i -> "TestClass" + i)
                .toList();
        final GradingSelect tooManyClasses = new GradingSelect(classes);
        assertThatThrownBy(() -> tooManyClasses.validate("s1", "Suite"))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(thrown -> {
                    final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                    assertThat(ex.getField()).isEqualTo("select.classes");
                    assertThat(ex.getSuiteId()).isEqualTo("s1");
                    assertThat(ex.getMessage())
                            .contains("limit exceeded")
                            .contains("101")
                            .contains("100");
                });
    }

    @Test
    @DisplayName("GradingSelect rejects more than 100 methods per suite")
    void testGradingSelectRejectsTooManyMethods() {
        final List<String> methods = java.util.stream.IntStream.rangeClosed(1, 101)
                .mapToObj(i -> "testMethod" + i)
                .toList();
        final GradingSelect tooManyMethods = new GradingSelect(List.of("SingleTestClass"), methods);
        assertThatThrownBy(() -> tooManyMethods.validate("s1", "Suite"))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(thrown -> {
                    final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                    assertThat(ex.getField()).isEqualTo("select.methods");
                    assertThat(ex.getSuiteId()).isEqualTo("s1");
                    assertThat(ex.getMessage())
                            .contains("limit exceeded")
                            .contains("101")
                            .contains("100");
                });
    }
}
