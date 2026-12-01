package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchedGradingJobs;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobTimeoutStep;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** Unit tests for {@link DispatchedJobWatchdog}. */
class DispatchedJobWatchdogTest {

    private static final int TIMEOUT_MINUTES = 3;
    private static final int BATCH_SIZE = 50;
    private static final Instant NOW = Instant.parse("2026-10-09T12:00:00Z");
    private static final UUID EXECUTION_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private static final class RecordingPort implements DispatchedGradingJobs {
        private final List<Instant> requestedThresholds = new ArrayList<>();
        private final List<Integer> requestedBatchSizes = new ArrayList<>();
        private List<GradingJob> batch = List.of();

        @Override
        public List<GradingJob> fetchStaleDispatched(final Instant threshold, final int batchSize) {
            requestedThresholds.add(threshold);
            requestedBatchSizes.add(batchSize);
            return batch;
        }
    }

    private final RecordingPort port = new RecordingPort();
    private final JobTimeoutStep step = mock(JobTimeoutStep.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final DispatchedJobWatchdog watchdog =
            new DispatchedJobWatchdog(port, step, clock, TIMEOUT_MINUTES, BATCH_SIZE);

    @Test
    void oneSweepAsksForTheConfiguredBatchSizeAndCalculatesThreshold() {
        watchdog.sweepStaleDispatched();

        assertEquals(List.of(BATCH_SIZE), port.requestedBatchSizes);
        final Instant expectedThreshold = NOW.minus(TIMEOUT_MINUTES, ChronoUnit.MINUTES);
        assertEquals(List.of(expectedThreshold), port.requestedThresholds);
    }

    @Test
    void aSweepWithAnEmptyBatchDoesNotFail() {
        assertDoesNotThrow(watchdog::sweepStaleDispatched);
        verify(step, Mockito.never()).process(any());
    }

    @Test
    void aSweepWithJobsProcessesEachJob() {
        final GradingJob job1 = GradingJob.dispatched(1L, EXECUTION_ID, NOW.minus(5, ChronoUnit.MINUTES));
        final GradingJob job2 = GradingJob.dispatched(2L, EXECUTION_ID, NOW.minus(10, ChronoUnit.MINUTES));
        port.batch = List.of(job1, job2);

        assertDoesNotThrow(watchdog::sweepStaleDispatched);

        assertEquals(1, port.requestedBatchSizes.size());
        verify(step, Mockito.times(2)).process(any());
    }

    @Test
    void aTimeoutMinutesBelowOneIsRejectedNamingTheProperty() {
        final IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> new DispatchedJobWatchdog(port, step, clock, 0, BATCH_SIZE));

        assertTrue(thrown.getMessage().contains("app.grading.coordinator.dispatched-timeout-minutes"));
        assertTrue(thrown.getMessage().contains("0"));
    }

    @Test
    void aBatchSizeBelowOneIsRejectedNamingTheProperty() {
        final IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> new DispatchedJobWatchdog(port, step, clock, TIMEOUT_MINUTES, 0));

        assertTrue(thrown.getMessage().contains("app.grading.coordinator.dispatched-batch-size"));
        assertTrue(thrown.getMessage().contains("0"));
    }

    @Test
    void nullDependenciesAreRejected() {
        assertThrows(NullPointerException.class,
                () -> new DispatchedJobWatchdog(null, step, clock, TIMEOUT_MINUTES, BATCH_SIZE));
        assertThrows(NullPointerException.class,
                () -> new DispatchedJobWatchdog(port, null, clock, TIMEOUT_MINUTES, BATCH_SIZE));
        assertThrows(NullPointerException.class,
                () -> new DispatchedJobWatchdog(port, step, null, TIMEOUT_MINUTES, BATCH_SIZE));
    }

    @Test
    void aNullBatchFromThePortThrowsIllegalStateException() {
        port.batch = null;

        final IllegalStateException thrown = assertThrows(
                IllegalStateException.class, watchdog::sweepStaleDispatched);

        assertTrue(thrown.getMessage().contains("fetchStaleDispatched"));
    }

    @Test
    void everyClaimedJobGoesThroughTheStepInOrder() {
        final GradingJob first = GradingJob.dispatched(1L, EXECUTION_ID, NOW.minus(5, ChronoUnit.MINUTES));
        final GradingJob second = GradingJob.dispatched(2L, EXECUTION_ID, NOW.minus(10, ChronoUnit.MINUTES));
        port.batch = List.of(first, second);

        watchdog.sweepStaleDispatched();

        final InOrder order = Mockito.inOrder(step);
        order.verify(step).process(first);
        order.verify(step).process(second);
    }

    @Test
    void aFailingJobDoesNotStopTheRestOfTheBatch() {
        final GradingJob bad = GradingJob.dispatched(1L, EXECUTION_ID, NOW.minus(5, ChronoUnit.MINUTES));
        final GradingJob good = GradingJob.dispatched(2L, EXECUTION_ID, NOW.minus(10, ChronoUnit.MINUTES));
        port.batch = List.of(bad, good);
        doThrow(new RuntimeException("processing failed")).when(step).process(bad);

        assertDoesNotThrow(watchdog::sweepStaleDispatched);

        verify(step).process(good);
    }

    @Test
    void anEmptySweepLogsAtDebugAndNotAtInfo() {
        final Logger logger = (Logger) LoggerFactory.getLogger(DispatchedJobWatchdog.class);
        final Level previousLevel = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            watchdog.sweepStaleDispatched();
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
        }

        assertThat(appender.list).noneSatisfy(event ->
                assertThat(event.getLevel()).isEqualTo(Level.INFO));
        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.DEBUG);
            assertThat(event.getFormattedMessage()).contains("0 stale job(s)");
        });
    }

    @Test
    void aSweepWithStaleJobsLogsAtInfoAndNotAtDebug() {
        final Logger logger = (Logger) LoggerFactory.getLogger(DispatchedJobWatchdog.class);
        final Level previousLevel = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            port.batch = List.of(GradingJob.dispatched(1L, EXECUTION_ID, NOW.minus(5, ChronoUnit.MINUTES)));
            watchdog.sweepStaleDispatched();
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
        }

        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.INFO);
            assertThat(event.getFormattedMessage()).contains("1 stale job(s)");
        });
        assertThat(appender.list).noneSatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.DEBUG);
            assertThat(event.getFormattedMessage()).contains("stale job(s)");
        });
    }
}
