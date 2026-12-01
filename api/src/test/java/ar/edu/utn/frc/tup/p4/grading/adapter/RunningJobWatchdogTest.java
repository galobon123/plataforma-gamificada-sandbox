package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.RunningGradingJobs;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobRunningTimeoutStep;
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

/** Unit tests for {@link RunningJobWatchdog}. */
class RunningJobWatchdogTest {

    private static final int MARGIN_SECONDS = 30;
    private static final Instant NOW = Instant.parse("2026-10-09T12:00:00Z");
    private static final UUID EXECUTION_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private static final class RecordingPort implements RunningGradingJobs {
        private final List<Instant> requestedTimes = new ArrayList<>();
        private final List<Integer> requestedMargins = new ArrayList<>();
        private List<GradingJob> batch = List.of();

        @Override
        public List<GradingJob> fetchStaleRunning(final Instant now, final int marginSeconds, final int limit) {
            requestedTimes.add(now);
            requestedMargins.add(marginSeconds);
            return batch;
        }

        @Override
        public List<GradingJob> fetchStaleRunning(final Instant now, final int marginSeconds) {
            return fetchStaleRunning(now, marginSeconds, DEFAULT_BATCH_SIZE);
        }
    }

    private final RecordingPort port = new RecordingPort();
    private final JobRunningTimeoutStep step = mock(JobRunningTimeoutStep.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final RunningJobWatchdog watchdog =
            new RunningJobWatchdog(port, step, clock, MARGIN_SECONDS);

    @Test
    void oneSweepPassesNowAndConfiguredMargin() {
        watchdog.sweepStaleRunning();

        assertEquals(List.of(NOW), port.requestedTimes);
        assertEquals(List.of(MARGIN_SECONDS), port.requestedMargins);
    }

    @Test
    void aSweepWithAnEmptyBatchDoesNotFail() {
        assertDoesNotThrow(watchdog::sweepStaleRunning);
        verify(step, Mockito.never()).process(any());
    }

    @Test
    void aSweepWithJobsProcessesEachJob() {
        final GradingJob job1 = GradingJob.running(1L, EXECUTION_ID, NOW.minus(5, ChronoUnit.MINUTES));
        final GradingJob job2 = GradingJob.running(2L, EXECUTION_ID, NOW.minus(10, ChronoUnit.MINUTES));
        port.batch = List.of(job1, job2);

        assertDoesNotThrow(watchdog::sweepStaleRunning);

        assertEquals(1, port.requestedMargins.size());
        verify(step, Mockito.times(2)).process(any());
    }

    @Test
    void aMarginBelowZeroIsRejectedNamingTheProperty() {
        final IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> new RunningJobWatchdog(port, step, clock, -1));

        assertTrue(thrown.getMessage().contains("app.grading.coordinator.running-timeout-margin-seconds"));
        assertTrue(thrown.getMessage().contains("-1"));
    }

    @Test
    void nullDependenciesAreRejected() {
        assertThrows(NullPointerException.class,
                () -> new RunningJobWatchdog(null, step, clock, MARGIN_SECONDS));
        assertThrows(NullPointerException.class,
                () -> new RunningJobWatchdog(port, null, clock, MARGIN_SECONDS));
        assertThrows(NullPointerException.class,
                () -> new RunningJobWatchdog(port, step, null, MARGIN_SECONDS));
    }

    @Test
    void aNullBatchFromThePortThrowsIllegalStateException() {
        port.batch = null;

        final IllegalStateException thrown = assertThrows(
                IllegalStateException.class, watchdog::sweepStaleRunning);

        assertTrue(thrown.getMessage().contains("fetchStaleRunning"));
    }

    @Test
    void everyClaimedJobGoesThroughTheStepInOrder() {
        final GradingJob first = GradingJob.running(1L, EXECUTION_ID, NOW.minus(5, ChronoUnit.MINUTES));
        final GradingJob second = GradingJob.running(2L, EXECUTION_ID, NOW.minus(10, ChronoUnit.MINUTES));
        port.batch = List.of(first, second);

        watchdog.sweepStaleRunning();

        final InOrder order = Mockito.inOrder(step);
        order.verify(step).process(first);
        order.verify(step).process(second);
    }

    @Test
    void aFailingJobDoesNotStopTheRestOfTheBatch() {
        final GradingJob bad = GradingJob.running(1L, EXECUTION_ID, NOW.minus(5, ChronoUnit.MINUTES));
        final GradingJob good = GradingJob.running(2L, EXECUTION_ID, NOW.minus(10, ChronoUnit.MINUTES));
        port.batch = List.of(bad, good);
        doThrow(new RuntimeException("processing failed")).when(step).process(bad);

        assertDoesNotThrow(watchdog::sweepStaleRunning);

        verify(step).process(good);
    }

    @Test
    void anEmptySweepLogsAtDebugAndNotAtInfo() {
        final Logger logger = (Logger) LoggerFactory.getLogger(RunningJobWatchdog.class);
        final Level previousLevel = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            watchdog.sweepStaleRunning();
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
        final Logger logger = (Logger) LoggerFactory.getLogger(RunningJobWatchdog.class);
        final Level previousLevel = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            port.batch = List.of(GradingJob.running(1L, EXECUTION_ID, NOW.minus(5, ChronoUnit.MINUTES)));
            watchdog.sweepStaleRunning();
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
