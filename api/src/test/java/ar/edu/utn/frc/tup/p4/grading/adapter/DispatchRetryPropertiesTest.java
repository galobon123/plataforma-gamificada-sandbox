package ar.edu.utn.frc.tup.p4.grading.adapter;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

/** Binding of the dispatch attempt cap (issue #422). */
class DispatchRetryPropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(DispatchRetryProperties.class)
    static class TestConfig {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfig.class);

    @Test
    void defaultsToThreeAttempts() {
        runner.run(context -> assertThat(context.getBean(DispatchRetryProperties.class).maxAttempts())
                .isEqualTo(3));
    }

    @Test
    void bindsTheConfiguredAttempts() {
        runner.withPropertyValues("app.grading.dispatch.max-attempts=5")
                .run(context -> assertThat(context.getBean(DispatchRetryProperties.class).maxAttempts())
                        .isEqualTo(5));
    }

    @Test
    void defaultsTheBackoffToMinuteScaleValues() {
        runner.run(context -> {
            final DispatchRetryProperties props = context.getBean(DispatchRetryProperties.class);
            assertThat(props.backoffInitialMs()).isEqualTo(30_000L);
            assertThat(props.backoffMultiplier()).isEqualTo(2.0);
            assertThat(props.backoffMaxMs()).isEqualTo(300_000L);
        });
    }

    @Test
    void bindsTheConfiguredBackoff() {
        runner.withPropertyValues("app.grading.dispatch.backoff-initial-ms=1000",
                        "app.grading.dispatch.backoff-multiplier=3",
                        "app.grading.dispatch.backoff-max-ms=9000")
                .run(context -> {
                    final DispatchRetryProperties props = context.getBean(DispatchRetryProperties.class);
                    assertThat(props.backoffInitialMs()).isEqualTo(1000L);
                    assertThat(props.backoffMultiplier()).isEqualTo(3.0);
                    assertThat(props.backoffMaxMs()).isEqualTo(9000L);
                });
    }

    @Test
    void rejectsANegativeInitialBackoff() {
        runner.withPropertyValues("app.grading.dispatch.backoff-initial-ms=-1")
                .run(context -> assertThat(context).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("app.grading.dispatch.backoff-initial-ms must not be negative"));
    }

    @Test
    void rejectsAMaxBelowTheInitialBackoff() {
        runner.withPropertyValues("app.grading.dispatch.backoff-initial-ms=5000",
                        "app.grading.dispatch.backoff-max-ms=1000")
                .run(context -> assertThat(context).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("app.grading.dispatch.backoff-max-ms must not be below"));
    }

    @Test
    void rejectsAMultiplierBelowOne() {
        runner.withPropertyValues("app.grading.dispatch.backoff-multiplier=0.5")
                .run(context -> assertThat(context).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("app.grading.dispatch.backoff-multiplier must be at least 1"));
    }

    @Test
    void rejectsACapBelowOne() {
        runner.withPropertyValues("app.grading.dispatch.max-attempts=0")
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause()
                        .hasMessageContaining("app.grading.dispatch.max-attempts must be at least 1, got 0"));
    }
}
