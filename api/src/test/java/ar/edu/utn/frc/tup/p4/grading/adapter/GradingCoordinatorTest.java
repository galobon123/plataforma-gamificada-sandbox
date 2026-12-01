package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.JobAttempts;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PendingGradingJobs;
import ar.edu.utn.frc.tup.p4.grading.usecase.PendingJobStep;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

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
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** Behavior of one coordinator cycle. */
class GradingCoordinatorTest {

    private static final int BATCH_SIZE = 7;

    /** Any execution id; the coordinator never reads it. */
    private static final UUID EXECUTION_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    /** Hand-made transaction manager that logs every begin and commit. */
    private static final class RecordingTransactionManager extends AbstractPlatformTransactionManager {

        private final List<String> events = new ArrayList<>();
        private boolean failNextJobCommit;

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(final Object transaction, final TransactionDefinition definition) {
            events.add("begin");
        }

        @Override
        protected void doCommit(final DefaultTransactionStatus status) {
            if (failNextJobCommit && events.contains("claim 1")) {
                failNextJobCommit = false;
                throw new UnexpectedRollbackException("envenenada");
            }
            events.add("commit");
        }

        @Override
        protected void doRollback(final DefaultTransactionStatus status) {
            events.add("rollback");
        }
    }

    /** Hand-made port that records what it was asked for. */
    private final class RecordingPort implements PendingGradingJobs {

        private final List<Integer> requestedSizes = new ArrayList<>();

        private final List<Long> claimedIds = new ArrayList<>();

        private final List<Integer> claimedRetryCounts = new ArrayList<>();
        private final List<Integer> claimedDispatchRetryCounts = new ArrayList<>();

        /** Jobs the per-job claim returns; a missing id means "no longer PENDING or locked". */
        private final Map<Long, GradingJob> claimable = new HashMap<>();

        private final Queue<List<GradingJob>> queuedBatches = new ArrayDeque<>();

        private List<GradingJob> batch = List.of();

        @Override
        public List<GradingJob> fetchPending(final int batchSize) {
            requestedSizes.add(batchSize);
            transactions.events.add("fetch");
            if (!queuedBatches.isEmpty()) {
                return queuedBatches.poll();
            }
            return batch;
        }

        @Override
        public Optional<GradingJob> claim(final long jobId, final int observedRetryCount,
                                          final int observedDispatchRetryCount) {
            claimedIds.add(jobId);
            claimedRetryCounts.add(observedRetryCount);
            claimedDispatchRetryCounts.add(observedDispatchRetryCount);
            transactions.events.add("claim " + jobId);
            return Optional.ofNullable(claimable.get(jobId));
        }

        private void offer(final GradingJob... jobs) {
            batch = List.of(jobs);
            for (final GradingJob job : jobs) {
                claimable.put(job.getJobId(), job);
            }
        }

        private void enqueueBatch(final GradingJob... jobs) {
            queuedBatches.add(List.of(jobs));
            for (final GradingJob job : jobs) {
                claimable.put(job.getJobId(), job);
            }
        }
    }

    private final RecordingTransactionManager transactions = new RecordingTransactionManager();

    private final RecordingPort port = new RecordingPort();

    private final PendingJobStep step = mock(PendingJobStep.class);

    private final GradingCoordinator coordinator = new GradingCoordinator(port, step, transactions, BATCH_SIZE);

    @Test
    void oneCycleAsksForTheConfiguredBatchSize() {
        coordinator.runCycle();

        assertEquals(List.of(BATCH_SIZE), port.requestedSizes);
    }

    @Test
    void aCycleWithAnEmptyBatchDoesNotFail() {
        assertDoesNotThrow(coordinator::runCycle);
    }

    @Test
    void aCycleWithJobsDoesNotFailAndAsksOnlyOnce() {
        port.offer(GradingJob.pending(1L, EXECUTION_ID), GradingJob.pending(2L, EXECUTION_ID));

        assertDoesNotThrow(coordinator::runCycle);

        assertEquals(1, port.requestedSizes.size());
        verify(step, Mockito.times(2)).process(any());
    }

    @Test
    void aBatchSizeOfZeroIsRejectedNamingTheProperty() {
        final IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new GradingCoordinator(port, step, transactions, 0));

        assertTrue(thrown.getMessage().contains("app.grading.coordinator.batch-size"));
    }

    @Test
    void aNegativeBatchSizeIsRejectedNamingTheProperty() {
        final IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new GradingCoordinator(port, step, transactions, -1));

        assertTrue(thrown.getMessage().contains("app.grading.coordinator.batch-size"));
        assertTrue(thrown.getMessage().contains("-1"));
    }

    @Test
    void aBatchSizeOfOneIsAccepted() {
        assertDoesNotThrow(() -> new GradingCoordinator(port, step, transactions, 1));
    }

    @Test
    void aNullBatchFromThePortIsAContractViolation() {
        port.batch = null;

        final IllegalStateException thrown = assertThrows(IllegalStateException.class, coordinator::runCycle);

        assertTrue(thrown.getMessage().contains("fetchPending"));
    }

    @Test
    void everyClaimedJobGoesThroughTheStepInOrder() {
        final GradingJob first = GradingJob.pending(1L, EXECUTION_ID);
        final GradingJob second = GradingJob.pending(2L, EXECUTION_ID);
        port.offer(first, second);

        coordinator.runCycle();

        final org.mockito.InOrder order = Mockito.inOrder(step);
        order.verify(step).process(first);
        order.verify(step).process(second);
    }

    @Test
    void aFailingJobDoesNotStopTheRestOfTheBatch() {
        final GradingJob bad = GradingJob.pending(1L, EXECUTION_ID);
        final GradingJob good = GradingJob.pending(2L, EXECUTION_ID);
        port.offer(bad, good);
        doThrow(new IllegalStateException("boom")).when(step).process(bad);

        assertDoesNotThrow(coordinator::runCycle);

        verify(step).process(good);
    }

    @Test
    void aTransactionExceptionOnOneJobDoesNotAbortTheRestOfTheBatch() {
        final GradingJob bad = GradingJob.pending(1L, EXECUTION_ID);
        final GradingJob good = GradingJob.pending(2L, EXECUTION_ID);
        port.offer(bad, good);
        transactions.failNextJobCommit = true;

        assertDoesNotThrow(coordinator::runCycle);

        verify(step).process(good);
    }

    // Issue #259: each job commits on its own, so DISPATCHED is visible
    // before the next job of the batch is even claimed.
    @Test
    void eachJobIsClaimedProcessedAndCommittedInItsOwnTransaction() {
        final GradingJob first = GradingJob.pending(1L, EXECUTION_ID);
        final GradingJob second = GradingJob.pending(2L, EXECUTION_ID);
        port.offer(first, second);
        doAnswer(inv -> transactions.events.add("process " + inv.<GradingJob>getArgument(0).getJobId()))
                .when(step).process(any());

        coordinator.runCycle();

        assertEquals(List.of(
                "begin", "fetch", "commit",
                "begin", "claim 1", "process 1", "commit",
                "begin", "claim 2", "process 2", "commit"), transactions.events);
    }

    @Test
    void theStepGetsTheFreshlyClaimedJobNotTheListedOne() {
        final GradingJob listed = GradingJob.pending(1L, EXECUTION_ID);
        final GradingJob claimed = GradingJob.pending(1L, EXECUTION_ID);
        port.batch = List.of(listed);
        port.claimable.put(1L, claimed);

        coordinator.runCycle();

        verify(step).process(claimed);
        verify(step, never()).process(listed);
    }

    // Review of #261: a listing that went stale because another coordinator
    // already counted a retry must not claim the job again.
    @Test
    void eachJobIsClaimedWithTheRetryCountSeenInTheListing() {
        final GradingInputs inputs = new GradingInputs(
                new RepoRef("o/a", "a".repeat(40)), new RepoRef("o/t", "b".repeat(40)), "ej1");
        port.offer(GradingJob.pending(1L, EXECUTION_ID, inputs, 2), GradingJob.pending(2L, EXECUTION_ID, inputs, 0));

        coordinator.runCycle();

        assertEquals(List.of(2, 0), port.claimedRetryCounts);
    }

    // Same guard for the dispatch counter (issue #422).
    @Test
    void eachJobIsClaimedWithTheDispatchRetryCountSeenInTheListing() {
        final GradingInputs inputs = new GradingInputs(
                new RepoRef("o/a", "a".repeat(40)), new RepoRef("o/t", "b".repeat(40)), "ej1");
        port.offer(GradingJob.pending(1L, EXECUTION_ID, inputs, new JobAttempts(0, 2), null),
                GradingJob.pending(2L, EXECUTION_ID, inputs, new JobAttempts(1, 0), null));

        coordinator.runCycle();

        assertEquals(List.of(0, 1), port.claimedRetryCounts);
        assertEquals(List.of(2, 0), port.claimedDispatchRetryCounts);
    }

    @Test
    void aJobThatCanNoLongerBeClaimedIsSkipped() {
        final GradingJob gone = GradingJob.pending(1L, EXECUTION_ID);
        final GradingJob next = GradingJob.pending(2L, EXECUTION_ID);
        port.batch = List.of(gone, next);
        port.claimable.put(2L, next);

        coordinator.runCycle();

        assertEquals(List.of(1L, 2L), port.claimedIds);
        verify(step, never()).process(gone);
        verify(step).process(next);
    }

    @Test
    void aFailingJobStillCommitsWhatItWroteLikeBefore() {
        final GradingJob bad = GradingJob.pending(1L, EXECUTION_ID);
        port.offer(bad);
        doThrow(new IllegalStateException("boom")).when(step).process(bad);

        coordinator.runCycle();

        assertEquals(List.of("begin", "fetch", "commit", "begin", "claim 1", "commit"), transactions.events);
    }

    @Test
    void anEmptyCycleLogsAtDebugAndNotAtInfo() {
        final Logger logger = (Logger) LoggerFactory.getLogger(GradingCoordinator.class);
        final Level previousLevel = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            coordinator.runCycle();
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
        }

        assertThat(appender.list).noneSatisfy(event ->
                assertThat(event.getLevel()).isEqualTo(Level.INFO));
        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.DEBUG);
            assertThat(event.getFormattedMessage()).contains("0 pending job(s)");
        });
    }

    @Test
    void aCycleWithPendingJobsLogsAtInfoAndNotAtDebug() {
        final Logger logger = (Logger) LoggerFactory.getLogger(GradingCoordinator.class);
        final Level previousLevel = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            port.offer(GradingJob.pending(1L, EXECUTION_ID));
            coordinator.runCycle();
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
        }

        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.INFO);
            assertThat(event.getFormattedMessage()).contains("1 pending job(s)");
        });
        assertThat(appender.list).noneSatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.DEBUG);
            assertThat(event.getFormattedMessage()).contains("pending job(s)");
        });
    }

    @Test
    void aFullBatchDrainsImmediatelyUntilAPartialBatchWithEachJobInItsOwnTransaction() {
        final GradingCoordinator smallBatchCoordinator = new GradingCoordinator(port, step, transactions, 2);
        final GradingJob first = GradingJob.pending(1L, EXECUTION_ID);
        final GradingJob second = GradingJob.pending(2L, EXECUTION_ID);
        final GradingJob third = GradingJob.pending(3L, EXECUTION_ID);
        port.enqueueBatch(first, second);
        port.enqueueBatch(third);
        doAnswer(inv -> transactions.events.add("process " + inv.<GradingJob>getArgument(0).getJobId()))
                .when(step).process(any());

        smallBatchCoordinator.runCycle();

        assertEquals(List.of(2, 2), port.requestedSizes);
        assertEquals(List.of(
                "begin", "fetch", "commit",
                "begin", "claim 1", "process 1", "commit",
                "begin", "claim 2", "process 2", "commit",
                "begin", "fetch", "commit",
                "begin", "claim 3", "process 3", "commit"), transactions.events);
    }

    @Test
    void aFullBatchFollowedByAnEmptyBatchStopsOnTheEmptyBatch() {
        final GradingCoordinator smallBatchCoordinator = new GradingCoordinator(port, step, transactions, 2);
        final GradingJob first = GradingJob.pending(1L, EXECUTION_ID);
        final GradingJob second = GradingJob.pending(2L, EXECUTION_ID);
        port.enqueueBatch(first, second);
        port.enqueueBatch();

        smallBatchCoordinator.runCycle();

        assertEquals(List.of(2, 2), port.requestedSizes);
        verify(step).process(first);
        verify(step).process(second);
    }

    @Test
    void continuousFullBatchesStopAtTheMaxBatchesPerCycleCap() {
        final GradingCoordinator smallBatchCoordinator = new GradingCoordinator(port, step, transactions, 2);
        port.offer(GradingJob.pending(1L, EXECUTION_ID), GradingJob.pending(2L, EXECUTION_ID));

        smallBatchCoordinator.runCycle();

        assertEquals(GradingCoordinator.MAX_BATCHES_PER_CYCLE, port.requestedSizes.size());
        verify(step, Mockito.times(GradingCoordinator.MAX_BATCHES_PER_CYCLE * 2)).process(any());
    }
}
