package ar.edu.utn.frc.tup.p4.grading.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** The retention window is pure arithmetic over the anchor (HU-1.2-T6). */
class RetentionPolicyTest {

    private static final Instant ANCHOR = Instant.parse("2026-10-08T12:00:00Z");

    @Test
    void addsTheWindowToTheAnchor() {
        final RetentionPolicy policy = new RetentionPolicy(Duration.ofDays(7));

        assertThat(policy.retentionUntil(ANCHOR)).isEqualTo(ANCHOR.plus(Duration.ofDays(7)));
    }

    @Test
    void rejectsANullWindow() {
        assertThatNullPointerException().isThrownBy(() -> new RetentionPolicy(null));
    }

    @Test
    void rejectsANonPositiveWindow() {
        assertThatIllegalArgumentException().isThrownBy(() -> new RetentionPolicy(Duration.ZERO));
        assertThatIllegalArgumentException().isThrownBy(() -> new RetentionPolicy(Duration.ofDays(-1)));
    }

    @Test
    void rejectsANullAnchor() {
        final RetentionPolicy policy = new RetentionPolicy(Duration.ofDays(7));

        assertThatNullPointerException().isThrownBy(() -> policy.retentionUntil(null));
    }
}
