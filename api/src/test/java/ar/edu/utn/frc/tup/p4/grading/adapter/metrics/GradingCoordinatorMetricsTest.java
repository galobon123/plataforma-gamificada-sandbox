package ar.edu.utn.frc.tup.p4.grading.adapter.metrics;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobStateCount;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link GradingCoordinatorMetrics} following TDD discipline.
 */
@ExtendWith(MockitoExtension.class)
class GradingCoordinatorMetricsTest {

    private static final Instant NOW = Instant.parse("2026-10-08T12:00:00Z");

    @Mock
    private GradingJobRepository repository;

    private MeterRegistry meterRegistry;
    private Clock clock;
    private GradingCoordinatorMetrics metrics;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        clock = Clock.fixed(NOW, ZoneId.of("UTC"));
        metrics = new GradingCoordinatorMetrics(repository, meterRegistry, clock);
    }

    @Test
    void registersAllSixStatesInGaugesWithZeroWhenNoJobsExist() {
        when(repository.countJobsByState()).thenReturn(List.of());

        for (GradingJobState state : GradingJobState.values()) {
            double count = meterRegistry.get("grading.jobs")
                    .tag("state", state.name())
                    .gauge()
                    .value();
            assertThat(count).isEqualTo(0.0);
        }
    }

    @Test
    void returnsCorrectJobCountsPerState() {
        when(repository.countJobsByState()).thenReturn(List.of(
                new GradingJobStateCount("PENDING", 5L),
                new GradingJobStateCount("DISPATCHED", 3L),
                new GradingJobStateCount("RUNNING", 2L),
                new GradingJobStateCount("COMPLETED", 10L),
                new GradingJobStateCount("INFRA_FAILED", 1L),
                new GradingJobStateCount("TIMED_OUT", 4L)
        ));

        assertThat(meterRegistry.get("grading.jobs").tag("state", "PENDING").gauge().value()).isEqualTo(5.0);
        assertThat(meterRegistry.get("grading.jobs").tag("state", "DISPATCHED").gauge().value()).isEqualTo(3.0);
        assertThat(meterRegistry.get("grading.jobs").tag("state", "RUNNING").gauge().value()).isEqualTo(2.0);
        assertThat(meterRegistry.get("grading.jobs").tag("state", "COMPLETED").gauge().value()).isEqualTo(10.0);
        assertThat(meterRegistry.get("grading.jobs").tag("state", "INFRA_FAILED").gauge().value()).isEqualTo(1.0);
        assertThat(meterRegistry.get("grading.jobs").tag("state", "TIMED_OUT").gauge().value()).isEqualTo(4.0);
    }

    @Test
    void computesOldestPendingAgeInSecondsFromInjectedClock() {
        Instant oldestPending = NOW.minusSeconds(45);
        when(repository.findOldestPendingCreatedAt()).thenReturn(Optional.of(oldestPending));

        double age = meterRegistry.get("grading.jobs.oldest.pending.age.seconds")
                .gauge()
                .value();

        assertThat(age).isEqualTo(45.0);
    }

    @Test
    void returnsZeroOldestPendingAgeWhenNoPendingJobExists() {
        when(repository.findOldestPendingCreatedAt()).thenReturn(Optional.empty());

        double age = meterRegistry.get("grading.jobs.oldest.pending.age.seconds")
                .gauge()
                .value();

        assertThat(age).isEqualTo(0.0);
    }

    @Test
    void computesOldestDispatchedAgeInSecondsFromInjectedClock() {
        when(repository.findOldestDispatchedAt()).thenReturn(Optional.of(NOW.minusSeconds(420)));

        double age = meterRegistry.get("grading.jobs.oldest.dispatched.age.seconds").gauge().value();

        assertThat(age).isEqualTo(420.0);
    }

    @Test
    void returnsZeroOldestDispatchedAgeWhenNoDispatchedJobExists() {
        when(repository.findOldestDispatchedAt()).thenReturn(Optional.empty());

        double age = meterRegistry.get("grading.jobs.oldest.dispatched.age.seconds").gauge().value();

        assertThat(age).isEqualTo(0.0);
    }

    @Test
    void returnsNanOldestDispatchedAgeOnRepositoryExceptionWithoutThrowing() {
        when(repository.findOldestDispatchedAt()).thenThrow(new RuntimeException("Database error"));

        double age = meterRegistry.get("grading.jobs.oldest.dispatched.age.seconds").gauge().value();

        assertThat(age).isNaN();
    }

    @Test
    void cachesOldestDispatchedAtWithinWindowAndRetriesAfterIt() {
        AtomicReference<Instant> currentInstant = new AtomicReference<>(NOW);
        Clock mutableClock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneId.of("UTC");
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return currentInstant.get();
            }
        };
        MeterRegistry localRegistry = new SimpleMeterRegistry();
        new GradingCoordinatorMetrics(repository, localRegistry, mutableClock);
        when(repository.findOldestDispatchedAt())
                .thenThrow(new RuntimeException("Database error"))
                .thenReturn(Optional.of(NOW.minusSeconds(60)));

        assertThat(localRegistry.get("grading.jobs.oldest.dispatched.age.seconds").gauge().value()).isNaN();
        assertThat(localRegistry.get("grading.jobs.oldest.dispatched.age.seconds").gauge().value()).isNaN();
        verify(repository, times(1)).findOldestDispatchedAt();

        currentInstant.set(NOW.plusSeconds(3));

        assertThat(localRegistry.get("grading.jobs.oldest.dispatched.age.seconds").gauge().value())
                .isEqualTo(63.0);
        verify(repository, times(2)).findOldestDispatchedAt();
    }

    @Test
    void returnsNanOnRepositoryExceptionWithoutThrowing() {
        when(repository.countJobsByState()).thenThrow(new RuntimeException("Database error"));
        when(repository.findOldestPendingCreatedAt()).thenThrow(new RuntimeException("Database error"));

        double stateCount = meterRegistry.get("grading.jobs")
                .tag("state", "PENDING")
                .gauge()
                .value();
        double age = meterRegistry.get("grading.jobs.oldest.pending.age.seconds")
                .gauge()
                .value();

        assertThat(stateCount).isNaN();
        assertThat(age).isNaN();
    }

    @Test
    void incrementsDownloadFailuresCounter() {
        assertThat(meterRegistry.get("grading.download.failures").counter().count()).isEqualTo(0.0);

        metrics.recordFailure();

        assertThat(meterRegistry.get("grading.download.failures").counter().count()).isEqualTo(1.0);
    }

    @Test
    void readsAllSixStateGaugesWithSingleDatabaseQuery() {
        AtomicInteger countCalls = new AtomicInteger();
        when(repository.countJobsByState()).thenAnswer(invocation -> {
            countCalls.incrementAndGet();
            return List.of(new GradingJobStateCount("PENDING", 5L));
        });

        for (GradingJobState state : GradingJobState.values()) {
            double value = meterRegistry.get("grading.jobs")
                    .tag("state", state.name())
                    .gauge()
                    .value();
            if (state == GradingJobState.PENDING) {
                assertThat(value).isEqualTo(5.0);
            } else {
                assertThat(value).isEqualTo(0.0);
            }
        }

        assertThat(countCalls.get()).isEqualTo(1);
        verify(repository, times(1)).countJobsByState();
    }

    @Test
    void queriesDatabaseAgainAfterCacheExpires() {
        AtomicReference<Instant> currentInstant = new AtomicReference<>(NOW);
        Clock mutableClock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneId.of("UTC");
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return currentInstant.get();
            }
        };
        MeterRegistry localRegistry = new SimpleMeterRegistry();
        GradingCoordinatorMetrics localMetrics = new GradingCoordinatorMetrics(repository, localRegistry, mutableClock);

        when(repository.countJobsByState()).thenReturn(List.of(new GradingJobStateCount("PENDING", 5L)));

        double firstRead = localRegistry.get("grading.jobs").tag("state", "PENDING").gauge().value();
        assertThat(firstRead).isEqualTo(5.0);
        verify(repository, times(1)).countJobsByState();

        currentInstant.set(NOW.plusSeconds(3));

        double secondRead = localRegistry.get("grading.jobs").tag("state", "PENDING").gauge().value();
        assertThat(secondRead).isEqualTo(5.0);
        verify(repository, times(2)).countJobsByState();
        assertThat(localMetrics).isNotNull();
    }

    @Test
    void cachesStateCountFailureForWindowAndRetriesAfterWindowExpires() {
        AtomicReference<Instant> currentInstant = new AtomicReference<>(NOW);
        Clock mutableClock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneId.of("UTC");
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return currentInstant.get();
            }
        };
        MeterRegistry localRegistry = new SimpleMeterRegistry();
        GradingCoordinatorMetrics localMetrics = new GradingCoordinatorMetrics(repository, localRegistry, mutableClock);

        when(repository.countJobsByState())
                .thenThrow(new RuntimeException("Database error"))
                .thenReturn(List.of(new GradingJobStateCount("PENDING", 5L)));

        for (GradingJobState state : GradingJobState.values()) {
            double value = localRegistry.get("grading.jobs")
                    .tag("state", state.name())
                    .gauge()
                    .value();
            assertThat(value).isNaN();
        }

        verify(repository, times(1)).countJobsByState();

        currentInstant.set(NOW.plusSeconds(3));

        double valueAfterWindow = localRegistry.get("grading.jobs")
                .tag("state", "PENDING")
                .gauge()
                .value();
        assertThat(valueAfterWindow).isEqualTo(5.0);

        verify(repository, times(2)).countJobsByState();
        assertThat(localMetrics).isNotNull();
    }

    @Test
    void cachesOldestPendingAgeFailureForWindowAndRetriesAfterWindowExpires() {
        AtomicReference<Instant> currentInstant = new AtomicReference<>(NOW);
        Clock mutableClock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneId.of("UTC");
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return currentInstant.get();
            }
        };
        MeterRegistry localRegistry = new SimpleMeterRegistry();
        GradingCoordinatorMetrics localMetrics = new GradingCoordinatorMetrics(repository, localRegistry, mutableClock);

        when(repository.findOldestPendingCreatedAt())
                .thenThrow(new RuntimeException("Database error"))
                .thenReturn(Optional.of(NOW.minusSeconds(30)));

        double firstRead = localRegistry.get("grading.jobs.oldest.pending.age.seconds").gauge().value();
        assertThat(firstRead).isNaN();

        double secondReadWithinWindow = localRegistry.get("grading.jobs.oldest.pending.age.seconds").gauge().value();
        assertThat(secondReadWithinWindow).isNaN();

        verify(repository, times(1)).findOldestPendingCreatedAt();

        currentInstant.set(NOW.plusSeconds(3));

        double readAfterWindow = localRegistry.get("grading.jobs.oldest.pending.age.seconds").gauge().value();
        assertThat(readAfterWindow).isEqualTo(33.0);

        verify(repository, times(2)).findOldestPendingCreatedAt();
    }

    @Test
    void cachesOldestPendingCreatedAtTimestampWithinWindowAndComputesAgeWithCurrentClock() {
        AtomicReference<Instant> currentInstant = new AtomicReference<>(NOW);
        Clock mutableClock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneId.of("UTC");
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return currentInstant.get();
            }
        };
        MeterRegistry localRegistry = new SimpleMeterRegistry();
        GradingCoordinatorMetrics localMetrics = new GradingCoordinatorMetrics(repository, localRegistry, mutableClock);

        Instant oldestCreatedAt = NOW.minusSeconds(40);
        when(repository.findOldestPendingCreatedAt())
                .thenReturn(Optional.of(oldestCreatedAt))
                .thenReturn(Optional.of(NOW.minusSeconds(10)));

        double read1 = localRegistry.get("grading.jobs.oldest.pending.age.seconds").gauge().value();
        assertThat(read1).isEqualTo(40.0);
        verify(repository, times(1)).findOldestPendingCreatedAt();

        currentInstant.set(NOW.plusSeconds(1));
        double read2 = localRegistry.get("grading.jobs.oldest.pending.age.seconds").gauge().value();
        assertThat(read2).isEqualTo(41.0);
        verify(repository, times(1)).findOldestPendingCreatedAt();

        currentInstant.set(NOW.plusSeconds(3));
        double read3 = localRegistry.get("grading.jobs.oldest.pending.age.seconds").gauge().value();
        assertThat(read3).isEqualTo(13.0);
        verify(repository, times(2)).findOldestPendingCreatedAt();
    }

    @Test
    void registersLatencyTimersForTerminalStatusesAtStartup() {
        for (String status : List.of("COMPLETED", "TIMEOUT", "MEMORY_LIMIT", "INTERNAL_ERROR")) {
            assertThat(meterRegistry.get("grading.jobs.queue.duration")
                    .tag("status", status)
                    .timer()).isNotNull();
            assertThat(meterRegistry.get("grading.jobs.queue.duration")
                    .tag("status", status)
                    .timer().count()).isZero();

            assertThat(meterRegistry.get("grading.jobs.execution.duration")
                    .tag("status", status)
                    .timer()).isNotNull();
            assertThat(meterRegistry.get("grading.jobs.execution.duration")
                    .tag("status", status)
                    .timer().count()).isZero();
        }
    }

    @Test
    void recordsQueueAndExecutionDurationOnJobCompletion() {
        Instant createdAt = NOW.minusSeconds(10);
        Instant claimedAt = NOW.minusSeconds(4);

        metrics.recordJobLatency(createdAt, claimedAt, "COMPLETED");

        assertThat(meterRegistry.get("grading.jobs.queue.duration")
                .tag("status", "COMPLETED")
                .timer().count()).isEqualTo(1);
        assertThat(meterRegistry.get("grading.jobs.queue.duration")
                .tag("status", "COMPLETED")
                .timer().totalTime(TimeUnit.SECONDS)).isEqualTo(6.0);

        assertThat(meterRegistry.get("grading.jobs.execution.duration")
                .tag("status", "COMPLETED")
                .timer().count()).isEqualTo(1);
        assertThat(meterRegistry.get("grading.jobs.execution.duration")
                .tag("status", "COMPLETED")
                .timer().totalTime(TimeUnit.SECONDS)).isEqualTo(4.0);
    }

    @Test
    void clampsNegativeDurationsToZero() {
        Instant createdAt = NOW.plusSeconds(10);
        Instant claimedAt = NOW.plusSeconds(5);

        metrics.recordJobLatency(createdAt, claimedAt, "TIMEOUT");

        assertThat(meterRegistry.get("grading.jobs.queue.duration")
                .tag("status", "TIMEOUT")
                .timer().count()).isEqualTo(1);
        assertThat(meterRegistry.get("grading.jobs.queue.duration")
                .tag("status", "TIMEOUT")
                .timer().totalTime(TimeUnit.SECONDS)).isZero();

        assertThat(meterRegistry.get("grading.jobs.execution.duration")
                .tag("status", "TIMEOUT")
                .timer().count()).isEqualTo(1);
        assertThat(meterRegistry.get("grading.jobs.execution.duration")
                .tag("status", "TIMEOUT")
                .timer().totalTime(TimeUnit.SECONDS)).isZero();
    }

    @Test
    void ignoresNullCreatedAtOrClaimedAtWithoutThrowing() {
        metrics.recordJobLatency(null, NOW, "COMPLETED");
        metrics.recordJobLatency(NOW, null, "COMPLETED");

        assertThat(meterRegistry.get("grading.jobs.queue.duration")
                .tag("status", "COMPLETED")
                .timer().count()).isZero();
        assertThat(meterRegistry.get("grading.jobs.execution.duration")
                .tag("status", "COMPLETED")
                .timer().count()).isZero();
    }

    @Test
    void recordsDynamicallyWhenStatusIsUnknownOrNew() {
        Instant createdAt = NOW.minusSeconds(5);
        Instant claimedAt = NOW.minusSeconds(2);

        metrics.recordJobLatency(createdAt, claimedAt, "CUSTOM_STATUS");

        assertThat(meterRegistry.get("grading.jobs.queue.duration")
                .tag("status", "CUSTOM_STATUS")
                .timer().count()).isEqualTo(1);
        assertThat(meterRegistry.get("grading.jobs.queue.duration")
                .tag("status", "CUSTOM_STATUS")
                .timer().totalTime(TimeUnit.SECONDS)).isEqualTo(3.0);

        assertThat(meterRegistry.get("grading.jobs.execution.duration")
                .tag("status", "CUSTOM_STATUS")
                .timer().count()).isEqualTo(1);
        assertThat(meterRegistry.get("grading.jobs.execution.duration")
                .tag("status", "CUSTOM_STATUS")
                .timer().totalTime(TimeUnit.SECONDS)).isEqualTo(2.0);
    }

    @Test
    void defaultsUnknownStatusWhenStatusIsNullOrBlank() {
        Instant createdAt = NOW.minusSeconds(5);
        Instant claimedAt = NOW.minusSeconds(2);

        metrics.recordJobLatency(createdAt, claimedAt, null);
        metrics.recordJobLatency(createdAt, claimedAt, "   ");

        assertThat(meterRegistry.get("grading.jobs.queue.duration")
                .tag("status", "UNKNOWN")
                .timer().count()).isEqualTo(2);
        assertThat(meterRegistry.get("grading.jobs.execution.duration")
                .tag("status", "UNKNOWN")
                .timer().count()).isEqualTo(2);
    }
    @Test
    void recordsNewStatusTagsConcurrentlyWithoutLosingSamples() throws InterruptedException {
        final int threads = 8;
        final int samplesPerThread = 50;
        final Instant createdAt = NOW.minusSeconds(5);
        final Instant claimedAt = NOW.minusSeconds(2);
        final CountDownLatch start = new CountDownLatch(1);
        final ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    start.await();
                    for (int sample = 0; sample < samplesPerThread; sample++) {
                        metrics.recordJobLatency(createdAt, claimedAt, "CONCURRENT_STATUS");
                    }
                    return null;
                });
            }
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        assertThat(meterRegistry.get("grading.jobs.queue.duration")
                .tag("status", "CONCURRENT_STATUS")
                .timer().count()).isEqualTo((long) threads * samplesPerThread);
        assertThat(meterRegistry.get("grading.jobs.execution.duration")
                .tag("status", "CONCURRENT_STATUS")
                .timer().count()).isEqualTo((long) threads * samplesPerThread);
    }

    @Test
    void latencySloBucketsIncludeExtendedIntervalsBeyond120Seconds() {
        assertThat(GradingCoordinatorMetrics.LATENCY_SLO_BUCKETS)
                .contains(java.time.Duration.ofSeconds(300), java.time.Duration.ofSeconds(600));
    }

    @Test
    void recordsDispatchAttempt() {
        metrics.recordAttempt(PipelineTargetKind.GITHUB_ACTIONS, "ok");
        metrics.recordAttempt(PipelineTargetKind.GITHUB_ACTIONS, "transient");
        metrics.recordAttempt(PipelineTargetKind.JENKINS, "permanent");

        assertThat(meterRegistry.get("grading.dispatch.attempts")
                .tag("kind", "GITHUB_ACTIONS")
                .tag("outcome", "ok")
                .counter().count()).isEqualTo(1.0);
        assertThat(meterRegistry.get("grading.dispatch.attempts")
                .tag("kind", "GITHUB_ACTIONS")
                .tag("outcome", "transient")
                .counter().count()).isEqualTo(1.0);
        assertThat(meterRegistry.get("grading.dispatch.attempts")
                .tag("kind", "JENKINS")
                .tag("outcome", "permanent")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    void recordsDispatchExhausted() {
        metrics.recordExhausted(PipelineTargetKind.GITHUB_ACTIONS);
        metrics.recordExhausted(PipelineTargetKind.JENKINS);

        assertThat(meterRegistry.get("grading.dispatch.exhausted")
                .tag("kind", "GITHUB_ACTIONS")
                .counter().count()).isEqualTo(1.0);
        assertThat(meterRegistry.get("grading.dispatch.exhausted")
                .tag("kind", "JENKINS")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    void recordsRedispatch() {
        metrics.recordRedispatch(PipelineTargetKind.JENKINS, PipelineTargetKind.GITHUB_ACTIONS);

        assertThat(meterRegistry.get("grading.redispatch")
                .tag("from", "JENKINS")
                .tag("to", "GITHUB_ACTIONS")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    void recordsResultWithClosedSetCause() {
        metrics.recordResult("GITHUB_ACTIONS", "COMPLETED", null);
        metrics.recordResult("GITHUB_ACTIONS", "INTERNAL_ERROR", "results_missing");
        metrics.recordResult("JENKINS", "INTERNAL_ERROR", "download_failed");
        metrics.recordResult("JENKINS", "TIMEOUT", "some_unexpected_code");

        assertThat(meterRegistry.get("grading.results")
                .tag("kind", "GITHUB_ACTIONS")
                .tag("status", "COMPLETED")
                .tag("cause", "none")
                .counter().count()).isEqualTo(1.0);
        assertThat(meterRegistry.get("grading.results")
                .tag("kind", "GITHUB_ACTIONS")
                .tag("status", "INTERNAL_ERROR")
                .tag("cause", "results_missing")
                .counter().count()).isEqualTo(1.0);
        assertThat(meterRegistry.get("grading.results")
                .tag("kind", "JENKINS")
                .tag("status", "INTERNAL_ERROR")
                .tag("cause", "download_failed")
                .counter().count()).isEqualTo(1.0);
        assertThat(meterRegistry.get("grading.results")
                .tag("kind", "JENKINS")
                .tag("status", "TIMEOUT")
                .tag("cause", "unknown")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    void recordsWebServiceCausesInsteadOfUnknown() {
        metrics.recordResult("JENKINS", "INTERNAL_ERROR", "service_runner_unavailable");
        metrics.recordResult("JENKINS", "INTERNAL_ERROR", "service_process_survived");

        assertThat(meterRegistry.get("grading.results").tag("cause", "service_runner_unavailable")
                .counter().count()).isEqualTo(1.0);
        assertThat(meterRegistry.get("grading.results").tag("cause", "service_process_survived")
                .counter().count()).isEqualTo(1.0);
    }
}
