package ar.edu.utn.frc.tup.p4.grading.domain.config;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GradingOverlapValidatorTest {

    private static GradingSuite suite(final String id, final String name, final List<String> classes) {
        return new GradingSuite(id, name, 10, new GradingSelect(classes, null), ScoringMode.PROPORTIONAL);
    }

    private static GradingSuite suiteWithMethods(final String id, final String name,
                                                 final List<String> classes, final List<String> methods) {
        return new GradingSuite(id, name, 10, new GradingSelect(classes, methods), ScoringMode.PROPORTIONAL);
    }

    @Test
    @DisplayName("Rejects whole Outer followed by whole Outer$Inner")
    void rejectsWholeOuterPlusWholeNestedClassOrder1() {
        final GradingSuite s1 = suite("suite-outer", "Suite Outer", List.of("com.example.Outer"));
        final GradingSuite s2 = suite("suite-inner", "Suite Inner", List.of("com.example.Outer$Inner"));

        assertThatThrownBy(() -> GradingOverlapValidator.validate(List.of(s1, s2)))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> {
                    final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                    assertThat(e.getSuiteId()).isEqualTo("suite-inner");
                    assertThat(e.getField()).isEqualTo("select.classes");
                    assertThat(e.getMessage())
                            .contains("test in two suites")
                            .contains("suite-inner")
                            .contains("suite-outer")
                            .contains("com.example.Outer$Inner");
                });
    }

    @Test
    @DisplayName("Rejects whole Outer$Inner followed by whole Outer")
    void rejectsWholeOuterPlusWholeNestedClassOrder2() {
        final GradingSuite s1 = suite("suite-inner", "Suite Inner", List.of("com.example.Outer$Inner"));
        final GradingSuite s2 = suite("suite-outer", "Suite Outer", List.of("com.example.Outer"));

        assertThatThrownBy(() -> GradingOverlapValidator.validate(List.of(s1, s2)))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> {
                    final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                    assertThat(e.getSuiteId()).isEqualTo("suite-outer");
                    assertThat(e.getField()).isEqualTo("select.classes");
                    assertThat(e.getMessage())
                            .contains("test in two suites")
                            .contains("suite-outer")
                            .contains("suite-inner")
                            .contains("com.example.Outer");
                });
    }

    @Test
    @DisplayName("Rejects whole Outer followed by methods of Outer$Inner")
    void rejectsWholeOuterPlusMethodsOfNestedClassOrder1() {
        final GradingSuite s1 = suite("suite-outer", "Suite Outer", List.of("com.example.Outer"));
        final GradingSuite s2 = suiteWithMethods("suite-inner", "Suite Inner",
                List.of("com.example.Outer$Inner"), List.of("testAddition"));

        assertThatThrownBy(() -> GradingOverlapValidator.validate(List.of(s1, s2)))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> {
                    final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                    assertThat(e.getSuiteId()).isEqualTo("suite-inner");
                    assertThat(e.getField()).isEqualTo("select.methods");
                    assertThat(e.getMessage())
                            .contains("test in two suites")
                            .contains("suite-inner")
                            .contains("suite-outer")
                            .contains("com.example.Outer$Inner");
                });
    }

    @Test
    @DisplayName("Rejects methods of Outer$Inner followed by whole Outer")
    void rejectsWholeOuterPlusMethodsOfNestedClassOrder2() {
        final GradingSuite s1 = suiteWithMethods("suite-inner", "Suite Inner",
                List.of("com.example.Outer$Inner"), List.of("testAddition"));
        final GradingSuite s2 = suite("suite-outer", "Suite Outer", List.of("com.example.Outer"));

        assertThatThrownBy(() -> GradingOverlapValidator.validate(List.of(s1, s2)))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> {
                    final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                    assertThat(e.getSuiteId()).isEqualTo("suite-outer");
                    assertThat(e.getField()).isEqualTo("select.classes");
                    assertThat(e.getMessage())
                            .contains("test in two suites")
                            .contains("suite-outer")
                            .contains("suite-inner")
                            .contains("com.example.Outer");
                });
    }

    @Test
    @DisplayName("Accepts methods of Outer plus methods of Outer$Inner")
    void acceptsMethodsOfOuterPlusMethodsOfNestedClass() {
        final GradingSuite s1 = suiteWithMethods("suite-outer", "Suite Outer",
                List.of("com.example.Outer"), List.of("testOuter"));
        final GradingSuite s2 = suiteWithMethods("suite-inner", "Suite Inner",
                List.of("com.example.Outer$Inner"), List.of("testInner"));

        assertThatCode(() -> GradingOverlapValidator.validate(List.of(s1, s2)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Accepts sibling classes sharing prefix without dollar separator")
    void acceptsSiblingClassesSharingPrefix() {
        final GradingSuite s1 = suite("suite-calc", "Suite Calc", List.of("com.example.CalculatorTest"));
        final GradingSuite s2 = suite("suite-helper", "Suite Helper", List.of("com.example.CalculatorTestHelper"));
        final GradingSuite s3 = suite("suite-two", "Suite Two", List.of("com.example.CalculatorTest2"));

        assertThatCode(() -> GradingOverlapValidator.validate(List.of(s1, s2, s3)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Rejects deeper nesting Outer$A$B with whole Outer or Outer$A")
    void rejectsDeeperNesting() {
        final GradingSuite s1 = suite("suite-outer", "Suite Outer", List.of("com.example.Outer"));
        final GradingSuite s2 = suite("suite-deep", "Suite Deep", List.of("com.example.Outer$A$B"));

        assertThatThrownBy(() -> GradingOverlapValidator.validate(List.of(s1, s2)))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> {
                    final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                    assertThat(e.getSuiteId()).isEqualTo("suite-deep");
                    assertThat(e.getField()).isEqualTo("select.classes");
                });

        final GradingSuite s3 = suiteWithMethods("suite-deep-methods", "Suite Deep Methods",
                List.of("com.example.Outer$A$B"), List.of("testDeep"));

        assertThatThrownBy(() -> GradingOverlapValidator.validate(List.of(s1, s3)))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> {
                    final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                    assertThat(e.getSuiteId()).isEqualTo("suite-deep-methods");
                    assertThat(e.getField()).isEqualTo("select.methods");
                });
    }

    @Test
    @DisplayName("Rejects nested classes in the same suite as a local conflict")
    void rejectsNestedClassWithinSameSuite() {
        final GradingSuite s1 = suite("suite-single", "Single Suite",
                List.of("com.example.Outer", "com.example.Outer$Inner"));

        assertThatThrownBy(() -> GradingOverlapValidator.validate(List.of(s1)))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> {
                    final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                    assertThat(e.getSuiteId()).isEqualTo("suite-single");
                    assertThat(e.getField()).isEqualTo("select.classes");
                    assertThat(e.getMessage()).contains("local conflict");
                });
    }
}
