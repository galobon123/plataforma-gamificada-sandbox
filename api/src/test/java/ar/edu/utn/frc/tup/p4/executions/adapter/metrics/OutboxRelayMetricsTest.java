package ar.edu.utn.frc.tup.p4.executions.adapter.metrics;

import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.SpringDataOutboxRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxRelayMetricsTest {

    private static final Instant NOW = Instant.parse("2026-10-21T10:00:00Z");

    private SpringDataOutboxRepository repository;
    private MeterRegistry registry;
    private MutableClock clock;
    private OutboxRelayMetrics metrics;

    @BeforeEach
    void setUp() {
        repository = mock(SpringDataOutboxRepository.class);
        registry = new SimpleMeterRegistry();
        clock = new MutableClock(NOW);
        metrics = new OutboxRelayMetrics(repository, registry, clock);
    }

    @Test
    @DisplayName("Registers outbox gauges in the Micrometer registry")
    void registersGaugesInRegistry() {
        assertThat(registry.get("outbox.messages.pending").gauge()).isNotNull();
        assertThat(registry.get("outbox.messages.oldest.pending.age.seconds").gauge()).isNotNull();
        assertThat(registry.get("outbox.messages.quarantined").gauge()).isNotNull();
        assertThat(registry.get("outbox.messages.retrying").gauge()).isNotNull();
    }

    @Test
    @DisplayName("Reports pending rows waiting for a transient-failure retry (issue #563)")
    void returnsRetryingCountFromRepository() {
        when(repository.countRetrying()).thenReturn(4L);

        assertThat(registry.get("outbox.messages.retrying").gauge().value()).isEqualTo(4.0);
        assertThat(metrics.getRetryingCount()).isEqualTo(4.0);
        verify(repository, times(1)).countRetrying();
    }

    @Test
    @DisplayName("Returns pending and quarantined counts from repository")
    void returnsPendingAndQuarantinedCounts() {
        when(repository.countPending()).thenReturn(5L);
        when(repository.countQuarantined()).thenReturn(2L);

        double pending = registry.get("outbox.messages.pending").gauge().value();
        double quarantined = registry.get("outbox.messages.quarantined").gauge().value();

        assertThat(pending).isEqualTo(5.0);
        assertThat(quarantined).isEqualTo(2.0);
    }

    @Test
    @DisplayName("Computes oldest pending age in seconds, returns 0 if none, and clamps negative")
    void computesOldestPendingAgeSeconds() {
        when(repository.findOldestPendingCreatedAt())
                .thenReturn(Optional.of(NOW.minusSeconds(120)))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(NOW.plusSeconds(30)));

        double age120 = metrics.getOldestPendingAgeSeconds();
        assertThat(age120).isEqualTo(120.0);

        clock.advance(Duration.ofSeconds(3));
        double ageEmpty = metrics.getOldestPendingAgeSeconds();
        assertThat(ageEmpty).isEqualTo(0.0);

        clock.advance(Duration.ofSeconds(3));
        double ageNegative = metrics.getOldestPendingAgeSeconds();
        assertThat(ageNegative).isEqualTo(0.0);
    }

    @Test
    @DisplayName("Caches metrics within TTL and does not re-query repository")
    void cachesMetricsWithinTtl() {
        when(repository.countPending()).thenReturn(3L);
        when(repository.countQuarantined()).thenReturn(1L);
        when(repository.findOldestPendingCreatedAt()).thenReturn(Optional.of(NOW.minusSeconds(10)));

        assertThat(metrics.getPendingCount()).isEqualTo(3.0);
        assertThat(metrics.getPendingCount()).isEqualTo(3.0);
        verify(repository, times(1)).countPending();

        assertThat(metrics.getQuarantinedCount()).isEqualTo(1.0);
        assertThat(metrics.getQuarantinedCount()).isEqualTo(1.0);
        verify(repository, times(1)).countQuarantined();

        assertThat(metrics.getOldestPendingAgeSeconds()).isEqualTo(10.0);
        assertThat(metrics.getOldestPendingAgeSeconds()).isEqualTo(10.0);
        verify(repository, times(1)).findOldestPendingCreatedAt();

        clock.advance(Duration.ofSeconds(3));

        metrics.getPendingCount();
        verify(repository, times(2)).countPending();
    }

    @Test
    @DisplayName("Returns NaN and does not crash when repository fails")
    void handlesRepositoryFailureGracefully() {
        when(repository.countPending()).thenThrow(new RuntimeException("DB down"));
        when(repository.countQuarantined()).thenThrow(new RuntimeException("DB down"));
        when(repository.findOldestPendingCreatedAt()).thenThrow(new RuntimeException("DB down"));
        when(repository.countRetrying()).thenThrow(new RuntimeException("DB down"));

        assertThat(metrics.getRetryingCount()).isNaN();
        assertThat(metrics.getPendingCount()).isNaN();
        assertThat(metrics.getQuarantinedCount()).isNaN();
        assertThat(metrics.getOldestPendingAgeSeconds()).isNaN();
    }

    @Test
    @DisplayName("Registers outbox.publish.failures counter in the registry")
    void registersPublishFailuresCounter() {
        assertThat(registry.get("outbox.publish.failures").counter()).isNotNull();
        assertThat(registry.get("outbox.publish.failures").counter().count()).isZero();
    }

    @Test
    @DisplayName("Increments outbox.publish.failures counter on recordPublishFailure")
    void incrementsPublishFailuresCounter() {
        metrics.recordPublishFailure();
        metrics.recordPublishFailure();

        assertThat(registry.get("outbox.publish.failures").counter().count()).isEqualTo(2.0);
    }

    private static final class MutableClock extends Clock {
        private Instant currentInstant;
        private final ZoneOffset zone = ZoneOffset.UTC;

        MutableClock(Instant initialInstant) {
            this.currentInstant = initialInstant;
        }

        void advance(Duration duration) {
            this.currentInstant = this.currentInstant.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return zone;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return currentInstant;
        }
    }
}
