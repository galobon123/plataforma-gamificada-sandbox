package ar.edu.utn.frc.tup.p4.grading.domain.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardSelector;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The names under select.classes and select.methods follow the test framework of the profile. */
class GradingSelectVitestTest {

    @ParameterizedTest
    @ValueSource(strings = {"generated.test.js", "tests/math.spec.mjs", "a/b/c.test.cjs", "with space.test.js",
        "a.test.ts", "tests/math.spec.mts", "a/b/c.test.cts"})
    @DisplayName("a Vitest test file is a relative path ending in .test or .spec and a JavaScript or TypeScript extension")
    void acceptsTestFiles(final String file) {
        assertThat(GradingSelect.isValidVitestTestFile(file)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "ej4.BasicTest", "a.js", "a.ts", "/abs.test.js", "../up.test.js",
        "a/../b.test.js", "a//b.test.js", "./a.test.js", "a\\b.test.js", ".test.js", "a.test.js\n"})
    @DisplayName("anything else is not a Vitest test file")
    void refusesWhatIsNotATestFile(final String file) {
        assertThat(GradingSelect.isValidVitestTestFile(file)).isFalse();
    }

    @Test
    @DisplayName("a test file is at most 256 characters")
    void testFileLength() {
        final String limit = "a".repeat(256 - ".test.js".length()) + ".test.js";

        assertThat(GradingSelect.isValidVitestTestFile(limit)).isTrue();
        assertThat(GradingSelect.isValidVitestTestFile("a" + limit)).isFalse();
        assertThat(GradingSelect.isValidVitestTestFile(null)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"adds", "math > adds", "math > nested > adds", "it handles 'quotes' and 日本語",
        "with-dashes_and.dots (1)"})
    @DisplayName("a Vitest test name is the describe > it path")
    void acceptsTestNames(final String name) {
        assertThat(GradingSelect.isValidVitestTestName(name)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "math > ", " > adds", "math >  > adds", "bad\nname", "tab\tname"})
    @DisplayName("an empty segment or a control character is not a Vitest test name")
    void refusesWhatIsNotATestName(final String name) {
        assertThat(GradingSelect.isValidVitestTestName(name)).isFalse();
    }

    @Test
    @DisplayName("a test name is at most 256 characters and not null")
    void testNameLength() {
        assertThat(GradingSelect.isValidVitestTestName("n".repeat(256))).isTrue();
        assertThat(GradingSelect.isValidVitestTestName("n".repeat(257))).isFalse();
        assertThat(GradingSelect.isValidVitestTestName(null)).isFalse();
    }

    @Test
    @DisplayName("a selection with the Vitest syntax validates files and describe > it names")
    void validatesWithTheVitestSyntax() {
        final GradingSelect select = new GradingSelect(List.of("generated.test.js"), List.of("math > adds"),
                SelectorSyntax.VITEST);

        select.validate("basics");

        assertThat(select.getClasses()).containsExactly("generated.test.js");
        assertThat(select.getMethods()).containsExactly("math > adds");
    }

    @Test
    @DisplayName("a Java class name is refused by the Vitest syntax, with a message that says what is expected")
    void vitestRefusesJavaNames() {
        final GradingSelect select = new GradingSelect(List.of("ej4.BasicTest"), null, SelectorSyntax.VITEST);

        assertThatThrownBy(() -> select.validate("basics"))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageContaining("'ej4.BasicTest' is not a valid Vitest test file");
    }

    @Test
    @DisplayName("a describe > it name is refused by the Java syntax, which stays the default")
    void javaRefusesVitestNames() {
        assertThatThrownBy(() -> new GradingSelect(List.of("tests/generated.test.js")).validate("basics"))
                .isInstanceOf(InvalidGradingConfigurationException.class);
        assertThatThrownBy(() -> new GradingSelect(List.of("ej4.BasicTest"), List.of("math > adds")).validate("b"))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageContaining("is not a valid Java identifier");
    }

    @Test
    @DisplayName("a blank Vitest method is refused")
    void vitestRefusesABlankSegment() {
        final GradingSelect select = new GradingSelect(List.of("a.test.js"), List.of("math > "),
                SelectorSyntax.VITEST);

        assertThatThrownBy(() -> select.validate("basics"))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageContaining("is not a valid Vitest test name (describe > it)");
    }

    @Test
    @DisplayName("the syntax does not take part in the equality of a selection")
    void syntaxIsNotPartOfTheSelection() {
        assertThat(new GradingSelect(List.of("a.test.js"), null, SelectorSyntax.VITEST))
                .isEqualTo(new GradingSelect(List.of("a.test.js"), null, SelectorSyntax.JAVA));
    }

    @Test
    @DisplayName("ANY, for a stored grading.yml, accepts either syntax")
    void anyAcceptsBoth() {
        assertThat(SelectorSyntax.ANY.isValidClass("ej4.BasicTest")).isTrue();
        assertThat(SelectorSyntax.ANY.isValidClass("generated.test.js")).isTrue();
        assertThat(SelectorSyntax.ANY.isValidClass("not a name")).isFalse();
        assertThat(SelectorSyntax.ANY.isValidMethod("suma")).isTrue();
        assertThat(SelectorSyntax.ANY.isValidMethod("math > adds")).isTrue();
        assertThat(SelectorSyntax.ANY.isValidMethod("")).isFalse();
    }

    @Test
    @DisplayName("the syntax of a profile follows the selectors of its card types")
    void syntaxOfAProfile() {
        assertThat(SelectorSyntax.of(GradingProfileFixtures.JAVA21_DEFAULT)).isEqualTo(SelectorSyntax.JAVA);
        assertThat(SelectorSyntax.of(GradingProfileFixtures.NODE22_VITEST)).isEqualTo(SelectorSyntax.VITEST);
        assertThat(SelectorSyntax.of(null)).isEqualTo(SelectorSyntax.JAVA);
    }

    @Test
    @DisplayName("the catalog accepts the Vitest selector formats and still the Java ones")
    void catalogFormats() {
        assertThat(CardSelector.ALLOWED_FORMATS).containsExactlyInAnyOrder("java-binary-name", "java-identifier",
                "vitest-test-file", "vitest-test-name", "dotnet-type-name", "dotnet-method-name");
        assertThat(new CardSelector("classes", "Archivo", CardSelector.VITEST_TEST_FILE, 1, 1).format())
                .isEqualTo("vitest-test-file");
    }
}
