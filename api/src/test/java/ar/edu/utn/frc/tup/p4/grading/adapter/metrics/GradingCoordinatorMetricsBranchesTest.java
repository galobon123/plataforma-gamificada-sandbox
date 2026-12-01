package ar.edu.utn.frc.tup.p4.grading.adapter.metrics;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobStateCount;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * Unit tests covering boundary and defensive branches of {@link GradingCoordinatorMetrics}.
 */
@ExtendWith(MockitoExtension.class)
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
class GradingCoordinatorMetricsBranchesTest {

    private static final Instant NOW = Instant.parse("2026-10-24T12:00:00Z");
    private static final String UNKNOWN_TAG = "UNKNOWN";
    private static final String NONE_TAG = "none";
    private static final String QUEUE_DURATION = "grading.jobs.queue.duration";
    private static final String EXECUTION_DURATION = "grading.jobs.execution.duration";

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

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void recordAttemptWithNullKindAndNullOrBlankOutcomeUsesDefaults() {
        metrics.recordAttempt(null, null);
        metrics.recordAttempt(null, "   ");
        metrics.recordAttempt(PipelineTargetKind.GITHUB_ACTIONS, "  transient  ");

        assertThat(meterRegistry.get(GradingCoordinatorMetrics.DISPATCH_ATTEMPTS_METRIC)
                .tag(GradingCoordinatorMetrics.TAG_KIND, UNKNOWN_TAG)
                .tag(GradingCoordinatorMetrics.TAG_OUTCOME, "unknown")
                .counter().count()).isEqualTo(2.0);

        assertThat(meterRegistry.get(GradingCoordinatorMetrics.DISPATCH_ATTEMPTS_METRIC)
                .tag(GradingCoordinatorMetrics.TAG_KIND, "GITHUB_ACTIONS")
                .tag(GradingCoordinatorMetrics.TAG_OUTCOME, "transient")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    void recordExhaustedWithNullKindUsesUnknownTag() {
        metrics.recordExhausted(null);

        assertThat(meterRegistry.get(GradingCoordinatorMetrics.DISPATCH_EXHAUSTED_METRIC)
                .tag(GradingCoordinatorMetrics.TAG_KIND, UNKNOWN_TAG)
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    void recordRedispatchWithNullSourcesUsesUnknownTag() {
        metrics.recordRedispatch(null, null);
        metrics.recordRedispatch(PipelineTargetKind.JENKINS, null);
        metrics.recordRedispatch(null, PipelineTargetKind.GITHUB_ACTIONS);

        assertThat(meterRegistry.get(GradingCoordinatorMetrics.REDISPATCH_METRIC)
                .tag(GradingCoordinatorMetrics.TAG_FROM, UNKNOWN_TAG)
                .tag(GradingCoordinatorMetrics.TAG_TO, UNKNOWN_TAG)
                .counter().count()).isEqualTo(1.0);

        assertThat(meterRegistry.get(GradingCoordinatorMetrics.REDISPATCH_METRIC)
                .tag(GradingCoordinatorMetrics.TAG_FROM, "JENKINS")
                .tag(GradingCoordinatorMetrics.TAG_TO, UNKNOWN_TAG)
                .counter().count()).isEqualTo(1.0);

        assertThat(meterRegistry.get(GradingCoordinatorMetrics.REDISPATCH_METRIC)
                .tag(GradingCoordinatorMetrics.TAG_FROM, UNKNOWN_TAG)
                .tag(GradingCoordinatorMetrics.TAG_TO, "GITHUB_ACTIONS")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    void recordResultWithNullOrBlankFieldsFallsBackToDefaults() {
        metrics.recordResult(null, null, null);
        metrics.recordResult("   ", "   ", "   ");
        metrics.recordResult(" GITHUB_ACTIONS ", " COMPLETED ", "NONE");
        metrics.recordResult("JENKINS", "INTERNAL_ERROR", "  RUNNER_FAILED  ");
        metrics.recordResult("JENKINS", "TIMEOUT", "unrecognized_arbitrary_cause");

        assertThat(meterRegistry.get(GradingCoordinatorMetrics.RESULTS_METRIC)
                .tag(GradingCoordinatorMetrics.TAG_KIND, UNKNOWN_TAG)
                .tag(GradingCoordinatorMetrics.TAG_STATUS, UNKNOWN_TAG)
                .tag(GradingCoordinatorMetrics.TAG_CAUSE, NONE_TAG)
                .counter().count()).isEqualTo(2.0);

        assertThat(meterRegistry.get(GradingCoordinatorMetrics.RESULTS_METRIC)
                .tag(GradingCoordinatorMetrics.TAG_KIND, "GITHUB_ACTIONS")
                .tag(GradingCoordinatorMetrics.TAG_STATUS, "COMPLETED")
                .tag(GradingCoordinatorMetrics.TAG_CAUSE, NONE_TAG)
                .counter().count()).isEqualTo(1.0);

        assertThat(meterRegistry.get(GradingCoordinatorMetrics.RESULTS_METRIC)
                .tag(GradingCoordinatorMetrics.TAG_KIND, "JENKINS")
                .tag(GradingCoordinatorMetrics.TAG_STATUS, "INTERNAL_ERROR")
                .tag(GradingCoordinatorMetrics.TAG_CAUSE, "runner_failed")
                .counter().count()).isEqualTo(1.0);

        assertThat(meterRegistry.get(GradingCoordinatorMetrics.RESULTS_METRIC)
                .tag(GradingCoordinatorMetrics.TAG_KIND, "JENKINS")
                .tag(GradingCoordinatorMetrics.TAG_STATUS, "TIMEOUT")
                .tag(GradingCoordinatorMetrics.TAG_CAUSE, "unknown")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    void recordQueueDurationWithNullDoesNotRecord() {
        metrics.recordQueueDuration(null, "COMPLETED");

        assertThat(meterRegistry.get(QUEUE_DURATION)
                .tag("status", "COMPLETED")
                .timer().count()).isZero();
    }

    @Test
    void recordQueueDurationWithNegativeDurationClampsToZero() {
        metrics.recordQueueDuration(Duration.ofSeconds(-10), "COMPLETED");

        assertThat(meterRegistry.get(QUEUE_DURATION)
                .tag("status", "COMPLETED")
                .timer().count()).isEqualTo(1);
        assertThat(meterRegistry.get(QUEUE_DURATION)
                .tag("status", "COMPLETED")
                .timer().totalTime(TimeUnit.SECONDS)).isZero();
    }

    @Test
    void recordExecutionDurationWithNullDoesNotRecord() {
        metrics.recordExecutionDuration(null, "COMPLETED");

        assertThat(meterRegistry.get(EXECUTION_DURATION)
                .tag("status", "COMPLETED")
                .timer().count()).isZero();
    }

    @Test
    void recordExecutionDurationWithNegativeDurationClampsToZero() {
        metrics.recordExecutionDuration(Duration.ofSeconds(-5), "COMPLETED");

        assertThat(meterRegistry.get(EXECUTION_DURATION)
                .tag("status", "COMPLETED")
                .timer().count()).isEqualTo(1);
        assertThat(meterRegistry.get(EXECUTION_DURATION)
                .tag("status", "COMPLETED")
                .timer().totalTime(TimeUnit.SECONDS)).isZero();
    }

    @Test
    void getOldestPendingAgeSecondsClampsNegativeAgeToZero() {
        Instant inFuture = NOW.plusSeconds(30);
        when(repository.findOldestPendingCreatedAt()).thenReturn(Optional.of(inFuture));

        double age = meterRegistry.get("grading.jobs.oldest.pending.age.seconds").gauge().value();

        assertThat(age).isEqualTo(0.0);
    }

    @Test
    void countJobsByStateIgnoresEntriesWithNullStateWithoutThrowing() {
        when(repository.countJobsByState()).thenReturn(List.of(
                new GradingJobStateCount(null, 99L),
                new GradingJobStateCount("RUNNING", 3L)
        ));

        assertThat(meterRegistry.get("grading.jobs").tag("state", "RUNNING").gauge().value()).isEqualTo(3.0);
        assertThat(meterRegistry.get("grading.jobs").tag("state", "PENDING").gauge().value()).isEqualTo(0.0);
    }

    @Test
    void recordFailureInsideActiveTransactionDefersIncrementUntilAfterCommit() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            TransactionSynchronizationManager.setActualTransactionActive(true);

            metrics.recordFailure();

            assertThat(meterRegistry.get("grading.download.failures").counter().count()).isZero();

            List<TransactionSynchronization> synchronizations =
                    TransactionSynchronizationManager.getSynchronizations();
            assertThat(synchronizations).hasSize(1);
            synchronizations.get(0).afterCommit();

            assertThat(meterRegistry.get("grading.download.failures").counter().count()).isEqualTo(1.0);
        } finally {
            TransactionSynchronizationManager.clear();
        }
    }
}
