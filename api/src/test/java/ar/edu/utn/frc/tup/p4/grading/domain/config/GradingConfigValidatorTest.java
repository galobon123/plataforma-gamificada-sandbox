package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GradingConfigValidatorTest {

    private static GradingSuite suite(final String id, final int points) {
        return new GradingSuite(id, "Suite " + id, points,
                new GradingSelect(List.of("ar.edu.utn." + id.replace('-', '_') + "Test")), ScoringMode.PROPORTIONAL);
    }

    private static GradingSuite suite(final String id, final BigDecimal points) {
        return new GradingSuite(id, "Suite " + id, points,
                new GradingSelect(List.of("ar.edu.utn." + id.replace('-', '_') + "Test")), ScoringMode.PROPORTIONAL);
    }

    private static List<GradingSuite> suitesWorth(final int... points) {
        final List<GradingSuite> suites = new ArrayList<>();
        for (int i = 0; i < points.length; i++) {
            suites.add(suite("s" + i, points[i]));
        }
        return suites;
    }

    private static GradingConfig configOf(final List<GradingSuite> suites) {
        return new GradingConfig(1, "java21-junit", "img:1", null, suites);
    }

    @Nested
    @DisplayName("validate(config): points are relative weights (#722)")
    class ValidateOrder {

        @Test
        @DisplayName("totals other than 100 are accepted: points are relative weights")
        void validateAcceptsAnyPositiveTotal() {
            assertThatCode(() -> GradingConfigValidator.validate(configOf(suitesWorth(40, 40)), GradingProfileFixtures.policy()))
                    .doesNotThrowAnyException();
            assertThatCode(() -> GradingConfigValidator.validate(configOf(suitesWorth(1, 1, 1)), GradingProfileFixtures.policy()))
                    .doesNotThrowAnyException();
            assertThatCode(() -> GradingConfigValidator.validate(configOf(suitesWorth(Integer.MAX_VALUE, Integer.MAX_VALUE)),
                    GradingProfileFixtures.policy())).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("a configuration adding up to 100 is still accepted")
        void validateAcceptsATotalOf100() {
            assertThatCode(() -> GradingConfigValidator.validate(configOf(suitesWorth(60, 40)), GradingProfileFixtures.policy()))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("decimal weights are accepted")
        void validateAcceptsDecimalWeights() {
            final List<GradingSuite> suites = List.of(suite("a", new BigDecimal("0.5")), suite("b", new BigDecimal("1.5")));

            assertThatCode(() -> GradingConfigValidator.validate(configOf(suites), GradingProfileFixtures.policy()))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("no suites and non-positive points are still rejected")
        void validateStillRejectsNoSuitesAndNonPositivePoints() {
            assertThatThrownBy(() -> GradingConfigValidator.validate(configOf(List.of()), GradingProfileFixtures.policy()))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .hasMessageContaining("at least one suite");
            assertThatThrownBy(() -> GradingConfigValidator.validate(configOf(suitesWorth(0, 100)), GradingProfileFixtures.policy()))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> assertThat(((InvalidGradingConfigurationException) thrown).getField())
                            .isEqualTo("points"));
        }

        @Test
        @DisplayName("a duplicate suite id is reported first")
        void duplicateIdIsReported() {
            final List<GradingSuite> duplicated = List.of(suite("basicos", 10), suite("BASICOS", 10));

            assertThatThrownBy(() -> GradingConfigValidator.validate(configOf(duplicated), GradingProfileFixtures.policy()))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getField()).isEqualTo("id");
                        assertThat(ex.getMessage()).contains("duplicate suite");
                    });
        }

        @Test
        @DisplayName("an overlap between suites is reported first")
        void overlapIsReported() {
            final GradingSelect sameClass = new GradingSelect(List.of("ar.edu.utn.BasicTest"));
            final List<GradingSuite> overlapping = List.of(
                    new GradingSuite("a", "A", 10, sameClass, ScoringMode.PROPORTIONAL),
                    new GradingSuite("b", "B", 10, sameClass, ScoringMode.PROPORTIONAL));

            assertThatThrownBy(() -> GradingConfigValidator.validate(configOf(overlapping), GradingProfileFixtures.policy()))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("b");
                        assertThat(ex.getField()).isEqualTo("select.classes");
                        assertThat(ex.getMessage()).contains("test in two suites");
                    });
        }

        @Test
        @DisplayName("a suite using a retired id is reported first")
        void retiredIdIsReported() {
            final List<GradingSuite> suites = List.of(suite("basicos", 10));
            final GradingConfig config = new GradingConfig(1, "java21-junit", "img:1", null, suites, List.of("BASICOS"));

            assertThatThrownBy(() -> GradingConfigValidator.validate(config, GradingProfileFixtures.policy()))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(thrown -> {
                        final InvalidGradingConfigurationException ex = (InvalidGradingConfigurationException) thrown;
                        assertThat(ex.getSuiteId()).isEqualTo("basicos");
                        assertThat(ex.getField()).isEqualTo("id");
                        assertThat(ex.getMessage()).contains("retired id");
                    });
        }
    }
}
