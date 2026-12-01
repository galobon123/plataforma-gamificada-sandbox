package ar.edu.utn.frc.tup.p4.grading.adapter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link DryRunLimitProperties} (HU-9.4-T1).
 */
class DryRunLimitPropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(DryRunLimitProperties.class)
    static class TestConfig {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfig.class);

    @Test
    @DisplayName("Loads default properties when none configured (average case)")
    void loadsDefaultProperties() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            final DryRunLimitProperties props = context.getBean(DryRunLimitProperties.class);
            assertThat(props.maxPerWindow()).isEqualTo(10);
            assertThat(props.window()).isEqualTo(Duration.ofHours(1));
            assertThat(props.maxInFlight()).isEqualTo(1);
            assertThat(props.inFlightRetryAfter()).isEqualTo(Duration.ofSeconds(30));
            assertThat(props.toDomainConfig().maxPerWindow()).isEqualTo(10);
        });
    }

    @Test
    @DisplayName("Binds custom positive properties (average case)")
    void bindsCustomPositiveProperties() {
        runner.withPropertyValues(
                "app.grading.dry-run.max-per-window=20",
                "app.grading.dry-run.window=PT2H",
                "app.grading.dry-run.max-in-flight=2",
                "app.grading.dry-run.in-flight-retry-after=PT45S")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    final DryRunLimitProperties props = context.getBean(DryRunLimitProperties.class);
                    assertThat(props.maxPerWindow()).isEqualTo(20);
                    assertThat(props.window()).isEqualTo(Duration.ofHours(2));
                    assertThat(props.maxInFlight()).isEqualTo(2);
                    assertThat(props.inFlightRetryAfter()).isEqualTo(Duration.ofSeconds(45));
                });
    }

    @Test
    @DisplayName("Fails startup when max-per-window is zero or negative (border and error cases)")
    void failsStartupWhenMaxPerWindowNotPositive() {
        runner.withPropertyValues("app.grading.dry-run.max-per-window=0")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalArgumentException.class)
                            .rootCause()
                            .hasMessageContaining("app.grading.dry-run.max-per-window must be positive");
                });

        runner.withPropertyValues("app.grading.dry-run.max-per-window=-5")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalArgumentException.class)
                            .rootCause()
                            .hasMessageContaining("app.grading.dry-run.max-per-window must be positive");
                });
    }

    @Test
    @DisplayName("Fails startup when max-in-flight is zero or negative (border and error cases)")
    void failsStartupWhenMaxInFlightNotPositive() {
        runner.withPropertyValues("app.grading.dry-run.max-in-flight=0")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalArgumentException.class)
                            .rootCause()
                            .hasMessageContaining("app.grading.dry-run.max-in-flight must be positive");
                });
    }

    @Test
    @DisplayName("Fails startup when window is zero or negative (border and error cases)")
    void failsStartupWhenWindowNotPositive() {
        runner.withPropertyValues("app.grading.dry-run.window=PT0S")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalArgumentException.class)
                            .rootCause()
                            .hasMessageContaining("app.grading.dry-run.window must be positive");
                });
    }
}
