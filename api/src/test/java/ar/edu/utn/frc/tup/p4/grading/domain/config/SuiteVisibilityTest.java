package ar.edu.utn.frc.tup.p4.grading.domain.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link SuiteVisibility}.
 */
class SuiteVisibilityTest {

    @Test
    @DisplayName("SuiteVisibility values and corresponding wire representations")
    void valuesAndWireRepresentation() {
        assertThat(SuiteVisibility.TESTS.getValue()).isEqualTo("tests");
        assertThat(SuiteVisibility.STATUS.getValue()).isEqualTo("status");
        assertThat(SuiteVisibility.SCORE.getValue()).isEqualTo("score");
        assertThat(SuiteVisibility.values()).containsExactly(
                SuiteVisibility.TESTS, SuiteVisibility.STATUS, SuiteVisibility.SCORE);
    }

    @Test
    @DisplayName("fromValue parses exact wire values")
    void fromValueExactMatches() {
        assertThat(SuiteVisibility.fromValue("tests")).isEqualTo(SuiteVisibility.TESTS);
        assertThat(SuiteVisibility.fromValue("status")).isEqualTo(SuiteVisibility.STATUS);
        assertThat(SuiteVisibility.fromValue("score")).isEqualTo(SuiteVisibility.SCORE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Tests", "TESTS", " tests", "tests ", "score ", "SCORE", "status\n", "oculto", ""})
    @DisplayName("fromValue rejects invalid or non-exact strings")
    void fromValueRejectsInvalidValues(final String invalid) {
        assertThatThrownBy(() -> SuiteVisibility.fromValue(invalid))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported suite visibility: '" + invalid + "'");
    }

    @Test
    @DisplayName("fromValue rejects null with descriptive message")
    void fromValueRejectsNull() {
        assertThatThrownBy(() -> SuiteVisibility.fromValue(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Suite visibility must not be null");
    }

    @Test
    @DisplayName("isValid accepts only exact wire values")
    void isValidStrictChecks() {
        assertThat(SuiteVisibility.isValid("tests")).isTrue();
        assertThat(SuiteVisibility.isValid("status")).isTrue();
        assertThat(SuiteVisibility.isValid("score")).isTrue();

        assertThat(SuiteVisibility.isValid(null)).isFalse();
        assertThat(SuiteVisibility.isValid("")).isFalse();
        assertThat(SuiteVisibility.isValid("Tests")).isFalse();
        assertThat(SuiteVisibility.isValid("TESTS")).isFalse();
        assertThat(SuiteVisibility.isValid(" tests ")).isFalse();
        assertThat(SuiteVisibility.isValid("score ")).isFalse();
        assertThat(SuiteVisibility.isValid("oculto")).isFalse();
    }
}
