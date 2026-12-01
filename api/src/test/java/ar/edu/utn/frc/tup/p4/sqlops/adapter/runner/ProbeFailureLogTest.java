package ar.edu.utn.frc.tup.p4.sqlops.adapter.runner;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ProbeFailureLogTest {
    private static final Instant START = Instant.parse("2026-10-31T10:00:00Z");
    private final ProbeFailureLog log = new ProbeFailureLog();

    @Test
    void theFirstFailureIsWarnedAndTheSameReasonIsQuietUntilTheReminder() {
        assertThat(log.shouldWarn("failed: A", START)).isTrue();
        assertThat(log.shouldWarn("failed: A", START.plusSeconds(30))).isFalse();
        assertThat(log.shouldWarn("failed: A", START.plus(ProbeFailureLog.REMINDER).minusSeconds(1))).isFalse();
        assertThat(log.shouldWarn("failed: A", START.plus(ProbeFailureLog.REMINDER))).isTrue();
    }

    @Test
    void aDifferentReasonIsWarnedAtOnce() {
        log.shouldWarn("failed: A", START);

        assertThat(log.shouldWarn("failed: B", START.plusSeconds(30))).isTrue();
        assertThat(log.shouldWarn("failed: B", START.plusSeconds(60))).isFalse();
    }

    @Test
    void afterARecoveryTheNextFailureIsWarnedAgain() {
        log.shouldWarn("failed: A", START);
        log.recovered();

        assertThat(log.shouldWarn("failed: A", START.plusSeconds(30))).isTrue();
    }
}
