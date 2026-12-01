package ar.edu.utn.frc.tup.p4.grading.domain.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/**
 * The registry is what stops one test from being scored twice. Nested classes are written with
 * {@code $}, so {@code Outer} also owns {@code Outer$Inner}.
 */
class SuiteTestRegistryTest {

    private final SuiteTestRegistry registry = new SuiteTestRegistry(8);

    private static GradingSuite suite(final String id, final String name) {
        return new GradingSuite(id, name, BigDecimal.TEN, null, ScoringMode.PROPORTIONAL, SuiteVisibility.TESTS);
    }

    @Test
    void distinctClassesAndMethodsAreAccepted() {
        final GradingSuite a = suite("a", null);
        final GradingSuite b = suite("b", null);

        assertThatCode(() -> {
            registry.registerWholeClass("pkg.One", a);
            registry.registerWholeClass("pkg.Two", b);
            registry.registerMethod("pkg.Three", "m1", a);
            registry.registerMethod("pkg.Three", "m2", b);
        }).doesNotThrowAnyException();
    }

    @Test
    void theSameClassTwiceInOneSuiteIsALocalConflict() {
        final GradingSuite a = suite("a", null);
        registry.registerWholeClass("pkg.One", a);

        assertThatThrownBy(() -> registry.registerWholeClass("pkg.One", a))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageStartingWith("local conflict: field 'select.classes' in suite 'a'");
    }

    @Test
    void theSameClassInTwoSuitesIsAnOverlapNamingBothSuites() {
        registry.registerWholeClass("pkg.One", suite("a", "First"));

        assertThatThrownBy(() -> registry.registerWholeClass("pkg.One", suite("b", null)))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageStartingWith("test in two suites")
                .hasMessageContaining("suite 'b'")
                .hasMessageContaining("suite 'a ('First')'");
    }

    @Test
    void theExceptionNamesTheOffendingSuiteAndField() {
        registry.registerWholeClass("pkg.One", suite("a", null));

        assertThatThrownBy(() -> registry.registerWholeClass("pkg.One", suite("b", null)))
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class, ex -> {
                    assertThat(ex.getField()).isEqualTo("select.classes");
                    assertThat(ex.getSuiteId()).isEqualTo("b");
                });
    }

    @Test
    void anOuterClassConflictsWithItsNestedClassInEitherOrder() {
        final SuiteTestRegistry outerFirst = new SuiteTestRegistry(4);
        outerFirst.registerWholeClass("pkg.Outer", suite("a", null));
        assertThatThrownBy(() -> outerFirst.registerWholeClass("pkg.Outer$Inner", suite("b", null)))
                .hasMessageContaining("conflicts with class 'pkg.Outer'");

        final SuiteTestRegistry innerFirst = new SuiteTestRegistry(4);
        innerFirst.registerWholeClass("pkg.Outer$Inner", suite("a", null));
        assertThatThrownBy(() -> innerFirst.registerWholeClass("pkg.Outer", suite("b", null)))
                .hasMessageContaining("conflicts with class 'pkg.Outer$Inner'");
    }

    @Test
    void aClassWhoseNameOnlySharesAPrefixIsNotNested() {
        registry.registerWholeClass("pkg.Order", suite("a", null));

        assertThatCode(() -> registry.registerWholeClass("pkg.OrderItem", suite("b", null)))
                .doesNotThrowAnyException();
    }

    @Test
    void aMethodOfAnAlreadySelectedWholeClassIsRejected() {
        registry.registerWholeClass("pkg.One", suite("a", null));

        assertThatThrownBy(() -> registry.registerMethod("pkg.One", "m", suite("b", null)))
                .hasMessageContaining("is already covered by the whole class in suite 'a'")
                .isInstanceOfSatisfying(InvalidGradingConfigurationException.class,
                        ex -> assertThat(ex.getField()).isEqualTo("select.methods"));
    }

    @Test
    void aMethodOfANestedClassIsCoveredByTheWholeOuterClass() {
        registry.registerWholeClass("pkg.Outer", suite("a", null));

        assertThatThrownBy(() -> registry.registerMethod("pkg.Outer$Inner", "m", suite("b", null)))
                .hasMessageContaining("is already covered by the whole class");
    }

    @Test
    void aWholeClassCannotBeAddedOnceOneOfItsMethodsIsSelected() {
        registry.registerMethod("pkg.One", "m", suite("a", null));

        assertThatThrownBy(() -> registry.registerWholeClass("pkg.One", suite("b", null)))
                .hasMessageContaining("whole class 'pkg.One' conflicts with a method already selected");
    }

    @Test
    void aWholeClassAlsoConflictsWithMethodsOfItsNestedClasses() {
        registry.registerMethod("pkg.One$Inner", "m", suite("a", null));

        assertThatThrownBy(() -> registry.registerWholeClass("pkg.One", suite("b", null)))
                .hasMessageContaining("conflicts with a method already selected");
    }

    @Test
    void theSameMethodTwiceInOneSuiteIsLocalAndInTwoSuitesIsCrossSuite() {
        final GradingSuite a = suite("a", null);
        registry.registerMethod("pkg.One", "m", a);

        assertThatThrownBy(() -> registry.registerMethod("pkg.One", "m", a))
                .hasMessageStartingWith("local conflict");
        assertThatThrownBy(() -> registry.registerMethod("pkg.One", "m", suite("b", null)))
                .hasMessageStartingWith("test in two suites")
                .hasMessageContaining("method 'm' of class 'pkg.One'");
    }

    @Test
    void methodsWithTheSameNameInDifferentClassesDoNotConflict() {
        registry.registerMethod("pkg.One", "m", suite("a", null));

        assertThatCode(() -> registry.registerMethod("pkg.Two", "m", suite("b", null)))
                .doesNotThrowAnyException();
    }
}
