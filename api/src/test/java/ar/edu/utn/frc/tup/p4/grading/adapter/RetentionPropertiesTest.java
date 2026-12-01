package ar.edu.utn.frc.tup.p4.grading.adapter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit and binding tests for {@link RetentionProperties} (issue #398).
 */
class RetentionPropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(RetentionProperties.class)
    static class TestConfig {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfig.class);

    @Test
    @DisplayName("Defaults outboxDuration to 30 days")
    void defaultsOutboxDurationToThirtyDays() {
        runner.run(context -> {
            final RetentionProperties properties = context.getBean(RetentionProperties.class);
            assertThat(properties.outboxDuration()).isEqualTo(Duration.ofDays(30));
            assertThat(properties.duration()).isEqualTo(Duration.ofDays(7));
            assertThat(properties.batchSize()).isEqualTo(100);
            assertThat(properties.fixedDelayMs()).isEqualTo(3_600_000L);
            assertThat(properties.enabled()).isFalse();
        });
    }

    @Test
    @DisplayName("Binds configured outbox duration")
    void bindsConfiguredOutboxDuration() {
        runner.withPropertyValues("app.retention.outbox-duration=60d")
                .run(context -> {
                    final RetentionProperties properties = context.getBean(RetentionProperties.class);
                    assertThat(properties.outboxDuration()).isEqualTo(Duration.ofDays(60));
                });
    }

    @Test
    @DisplayName("Rejects non-positive outbox-duration in binding")
    void rejectsNonPositiveOutboxDuration() {
        runner.withPropertyValues("app.retention.outbox-duration=0s")
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause()
                        .hasMessageContaining("app.retention.outbox-duration must be positive"));
    }


    @Test
    @DisplayName("Canonical constructor validates null or negative outboxDuration")
    void canonicalConstructorValidatesOutboxDuration() {
        assertThatThrownBy(() -> new RetentionProperties(true, Duration.ofDays(7), null, 1000L, 50))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("outboxDuration");

        assertThatThrownBy(() -> new RetentionProperties(true, Duration.ofDays(7), Duration.ZERO, 1000L, 50))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.retention.outbox-duration must be positive");

        assertThatThrownBy(() -> new RetentionProperties(true, Duration.ofDays(7), Duration.ofSeconds(-10), 1000L, 50))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.retention.outbox-duration must be positive");
    }
}
