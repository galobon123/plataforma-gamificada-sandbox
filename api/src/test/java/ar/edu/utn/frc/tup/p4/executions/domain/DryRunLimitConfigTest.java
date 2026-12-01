package ar.edu.utn.frc.tup.p4.executions.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link DryRunLimitConfig} (HU-9.4-T1).
 */
class DryRunLimitConfigTest {

    private static final Duration WINDOW = Duration.ofHours(1);
    private static final Duration RETRY_AFTER = Duration.ofSeconds(30);

    @Test
    @DisplayName("Accepts strictly positive parameters (average case)")
    void acceptsPositiveParameters() {
        final DryRunLimitConfig config = new DryRunLimitConfig(10, WINDOW, 1, RETRY_AFTER);

        assertThat(config.maxPerWindow()).isEqualTo(10);
        assertThat(config.window()).isEqualTo(WINDOW);
        assertThat(config.maxInFlight()).isEqualTo(1);
        assertThat(config.inFlightRetryAfter()).isEqualTo(RETRY_AFTER);
    }

    @Test
    @DisplayName("Rejects non-positive maxPerWindow (border and error cases)")
    void rejectsNonPositiveMaxPerWindow() {
        assertThatThrownBy(() -> new DryRunLimitConfig(0, WINDOW, 1, RETRY_AFTER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxPerWindow must be positive");
        assertThatThrownBy(() -> new DryRunLimitConfig(-1, WINDOW, 1, RETRY_AFTER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxPerWindow must be positive");
    }

    @Test
    @DisplayName("Rejects null, zero or negative window (border and error cases)")
    void rejectsInvalidWindow() {
        assertThatThrownBy(() -> new DryRunLimitConfig(10, null, 1, RETRY_AFTER))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new DryRunLimitConfig(10, Duration.ZERO, 1, RETRY_AFTER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("window must be positive");
        assertThatThrownBy(() -> new DryRunLimitConfig(10, Duration.ofSeconds(-1), 1, RETRY_AFTER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("window must be positive");
    }

    @Test
    @DisplayName("Rejects non-positive maxInFlight (border and error cases)")
    void rejectsNonPositiveMaxInFlight() {
        assertThatThrownBy(() -> new DryRunLimitConfig(10, WINDOW, 0, RETRY_AFTER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxInFlight must be positive");
        assertThatThrownBy(() -> new DryRunLimitConfig(10, WINDOW, -5, RETRY_AFTER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxInFlight must be positive");
    }

    @Test
    @DisplayName("Rejects null, zero or negative inFlightRetryAfter (border and error cases)")
    void rejectsInvalidInFlightRetryAfter() {
        assertThatThrownBy(() -> new DryRunLimitConfig(10, WINDOW, 1, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new DryRunLimitConfig(10, WINDOW, 1, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("inFlightRetryAfter must be positive");
        assertThatThrownBy(() -> new DryRunLimitConfig(10, WINDOW, 1, Duration.ofSeconds(-10)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("inFlightRetryAfter must be positive");
    }
}
