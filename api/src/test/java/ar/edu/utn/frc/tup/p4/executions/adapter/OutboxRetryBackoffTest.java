package ar.edu.utn.frc.tup.p4.executions.adapter;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OutboxRetryBackoffTest {

    private final OutboxRetryBackoff backoff =
            new OutboxRetryBackoff(Duration.ofSeconds(5), Duration.ofMinutes(5));

    @Test
    void firstFailureWaitsTheInitialDelay() {
        assertThat(backoff.delayFor(1)).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void delayDoublesWithEachConsecutiveFailure() {
        assertThat(backoff.delayFor(2)).isEqualTo(Duration.ofSeconds(10));
        assertThat(backoff.delayFor(3)).isEqualTo(Duration.ofSeconds(20));
        assertThat(backoff.delayFor(4)).isEqualTo(Duration.ofSeconds(40));
    }

    @Test
    void delayNeverExceedsTheConfiguredCap() {
        assertThat(backoff.delayFor(7)).isEqualTo(Duration.ofMinutes(5));
        assertThat(backoff.delayFor(1_000)).isEqualTo(Duration.ofMinutes(5));
        assertThat(backoff.delayFor(Integer.MAX_VALUE)).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void aHugeInitialDelayCannotOverflowTheShift() {
        OutboxRetryBackoff wide = new OutboxRetryBackoff(Duration.ofDays(1), Duration.ofDays(3650));

        assertThat(wide.delayFor(70)).isEqualTo(Duration.ofDays(3650));
    }

    @Test
    void zeroOrNegativeFailureCountIsTreatedAsTheFirstFailure() {
        assertThat(backoff.delayFor(0)).isEqualTo(Duration.ofSeconds(5));
        assertThat(backoff.delayFor(-3)).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void rejectsNonPositiveInitialDelay() {
        assertThatThrownBy(() -> new OutboxRetryBackoff(Duration.ZERO, Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("retry-initial-delay-ms");
    }

    @Test
    void rejectsMaxDelayBelowInitialDelay() {
        assertThatThrownBy(() -> new OutboxRetryBackoff(Duration.ofSeconds(10), Duration.ofSeconds(5)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("retry-max-delay-ms");
    }
}
