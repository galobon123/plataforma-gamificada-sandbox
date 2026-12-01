package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for custom execution limits (limits.timeoutSec and limits.memoryMb)
 * validating boundary values, profile limits, and error mapping between parser and checker.
 */
class GradingLimitsValidationTest {

    private static final String TEMPLATE = """
            schemaVersion: 1
            profile: java21-junit
            limits:
              timeoutSec: %s
              memoryMb: %s
            suites:
              - id: basicos
                name: "Casos basicos"
                points: 100
                select: { classes: ["ej4.BasicTest"] }
                scoring: proportional
            """;

    private final GradingProfileLimitPolicy policy = GradingProfileFixtures.policy();
    private final GradingYamlParser parser = new GradingYamlParser(policy);

    private static String yaml(final Object timeout, final Object memory) {
        return TEMPLATE.formatted(timeout, memory);
    }

    @Nested
    @DisplayName("timeoutSec boundary and format tests")
    class TimeoutSecTests {

        @Test
        @DisplayName("timeout of 1 is the minimum positive boundary and is accepted")
        void minimumPositiveTimeoutAccepted() {
            final String yaml = yaml(1, 512);
            final GradingConfig config = parser.parse(yaml);
            assertThat(config.getLimits().getTimeoutSec()).isEqualTo(1);
            assertThat(GradingConfigChecker.check(yaml, policy).issues()).isEmpty();
        }

        @Test
        @DisplayName("timeout matching the profile maximum (120s) is accepted")
        void profileMaxTimeoutAccepted() {
            final String yaml = yaml(120, 512);
            final GradingConfig config = parser.parse(yaml);
            assertThat(config.getLimits().getTimeoutSec()).isEqualTo(120);
            assertThat(GradingConfigChecker.check(yaml, policy).issues()).isEmpty();
        }

        @Test
        @DisplayName("timeout exceeding the profile maximum (121s) is rejected with LIMIT_EXCEEDED")
        void profileMaxPlusOneTimeoutRejected() {
            final String yaml = yaml(121, 512);
            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(ex -> {
                        final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                        assertThat(e.getField()).isEqualTo("limits.timeoutSec");
                        assertThat(e.getMessage()).contains("exceeds the profile maximum");
                    });
            assertThat(GradingConfigChecker.check(yaml, policy).issues())
                    .containsExactly(new GradingIssue("limits.timeoutSec", GradingRule.LIMIT_EXCEEDED, Map.of("max", 120)));
        }

        @Test
        @DisplayName("timeout of 0 is rejected with NON_POSITIVE")
        void zeroTimeoutRejected() {
            final String yaml = yaml(0, 512);
            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(ex -> {
                        final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                        assertThat(e.getField()).isEqualTo("limits.timeoutSec");
                        assertThat(e.getMessage()).contains("must be greater than 0");
                    });
            assertThat(GradingConfigChecker.check(yaml, policy).issues())
                    .containsExactly(new GradingIssue("limits.timeoutSec", GradingRule.NON_POSITIVE, Map.of("min", 1)));
        }

        @ParameterizedTest(name = "negative timeout: {0}")
        @ValueSource(strings = {"-1", "-60"})
        @DisplayName("negative timeout is rejected with NON_POSITIVE")
        void negativeTimeoutRejected(final String val) {
            final String yaml = yaml(val, 512);
            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(ex -> {
                        final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                        assertThat(e.getField()).isEqualTo("limits.timeoutSec");
                        assertThat(e.getMessage()).contains("must be greater than 0");
                    });
            assertThat(GradingConfigChecker.check(yaml, policy).issues())
                    .containsExactly(new GradingIssue("limits.timeoutSec", GradingRule.NON_POSITIVE, Map.of("min", 1)));
        }

        @ParameterizedTest(name = "non-integer timeout: {0}")
        @ValueSource(strings = {"60.5", "\"60\"", "fast"})
        @DisplayName("decimal or text timeout is rejected with INVALID_FORMAT")
        void nonIntegerTimeoutRejected(final String val) {
            final String yaml = yaml(val, 512);
            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(ex -> {
                        final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                        assertThat(e.getField()).isEqualTo("limits.timeoutSec");
                        assertThat(e.getMessage()).contains("must be an integer greater than 0");
                    });
            assertThat(GradingConfigChecker.check(yaml, policy).issues())
                    .containsExactly(new GradingIssue("limits.timeoutSec", GradingRule.INVALID_FORMAT, Map.of()));
        }
    }

    @Nested
    @DisplayName("memoryMb boundary and format tests")
    class MemoryMbTests {

        @Test
        @DisplayName("memory of 256 is the smallest one the profile allows and is accepted")
        void minimumPositiveMemoryAccepted() {
            final String yaml = yaml(60, 256);
            final GradingConfig config = parser.parse(yaml);
            assertThat(config.getLimits().getMemoryMb()).isEqualTo(256);
            assertThat(GradingConfigChecker.check(yaml, policy).issues()).isEmpty();
        }

        @Test
        @DisplayName("memory matching the profile maximum (1024MB) is accepted")
        void profileMaxMemoryAccepted() {
            final String yaml = yaml(60, 1024);
            final GradingConfig config = parser.parse(yaml);
            assertThat(config.getLimits().getMemoryMb()).isEqualTo(1024);
            assertThat(GradingConfigChecker.check(yaml, policy).issues()).isEmpty();
        }

        @Test
        @DisplayName("memory exceeding the profile maximum (1025MB) is rejected with LIMIT_EXCEEDED")
        void profileMaxPlusOneMemoryRejected() {
            final String yaml = yaml(60, 1025);
            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(ex -> {
                        final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                        assertThat(e.getField()).isEqualTo("limits.memoryMb");
                        assertThat(e.getMessage()).contains("exceeds the profile maximum");
                    });
            assertThat(GradingConfigChecker.check(yaml, policy).issues())
                    .containsExactly(new GradingIssue("limits.memoryMb", GradingRule.LIMIT_EXCEEDED, Map.of("max", 1024)));
        }

        @Test
        @DisplayName("memory of 0 is rejected with NON_POSITIVE")
        void zeroMemoryRejected() {
            final String yaml = yaml(60, 0);
            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(ex -> {
                        final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                        assertThat(e.getField()).isEqualTo("limits.memoryMb");
                        assertThat(e.getMessage()).contains("must be greater than 0");
                    });
            assertThat(GradingConfigChecker.check(yaml, policy).issues())
                    .containsExactly(new GradingIssue("limits.memoryMb", GradingRule.NON_POSITIVE, Map.of("min", 1)));
        }

        @ParameterizedTest(name = "negative memory: {0}")
        @ValueSource(strings = {"-1", "-512"})
        @DisplayName("negative memory is rejected with NON_POSITIVE")
        void negativeMemoryRejected(final String val) {
            final String yaml = yaml(60, val);
            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(ex -> {
                        final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                        assertThat(e.getField()).isEqualTo("limits.memoryMb");
                        assertThat(e.getMessage()).contains("must be greater than 0");
                    });
            assertThat(GradingConfigChecker.check(yaml, policy).issues())
                    .containsExactly(new GradingIssue("limits.memoryMb", GradingRule.NON_POSITIVE, Map.of("min", 1)));
        }

        @ParameterizedTest(name = "non-integer memory: {0}")
        @ValueSource(strings = {"512.5", "\"512\"", "huge"})
        @DisplayName("decimal or text memory is rejected with INVALID_FORMAT")
        void nonIntegerMemoryRejected(final String val) {
            final String yaml = yaml(60, val);
            assertThatThrownBy(() -> parser.parse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(ex -> {
                        final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                        assertThat(e.getField()).isEqualTo("limits.memoryMb");
                        assertThat(e.getMessage()).contains("must be an integer greater than 0");
                    });
            assertThat(GradingConfigChecker.check(yaml, policy).issues())
                    .containsExactly(new GradingIssue("limits.memoryMb", GradingRule.INVALID_FORMAT, Map.of()));
        }
    }

    @Nested
    @DisplayName("direct GradingLimits record tests")
    class DirectLimitsRecordTests {

        @Test
        @DisplayName("default constructor has null values")
        void defaultConstructorHasNulls() {
            final GradingLimits limits = new GradingLimits();
            assertThat(limits.timeoutSec()).isNull();
            assertThat(limits.memoryMb()).isNull();
            assertThat(limits.getTimeoutSec()).isNull();
            assertThat(limits.getMemoryMb()).isNull();
            limits.validate();
        }

        @Test
        @DisplayName("validate() without policy verifies positive bounds")
        void validateWithoutPolicy() {
            new GradingLimits(10, 256).validate();

            assertThatThrownBy(() -> new GradingLimits(0, 256).validate())
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .hasMessageContaining("limits.timeoutSec");

            assertThatThrownBy(() -> new GradingLimits(10, -5).validate())
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .hasMessageContaining("limits.memoryMb");
        }

        @Test
        @DisplayName("validate(profile, policy) checks against profile maxima")
        void validateWithProfilePolicy() {
            final GradingLimits valid = new GradingLimits(120, 1024);
            valid.validate("java21-junit", policy);

            assertThatThrownBy(() -> new GradingLimits(121, 1024).validate("java21-junit", policy))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .hasMessageContaining("limits.timeoutSec");

            assertThatThrownBy(() -> new GradingLimits(120, 1025).validate("java21-junit", policy))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .hasMessageContaining("limits.memoryMb");
        }
    }
}
