package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.executions.domain.port.OutboxCleaner;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository.RetentionAnchorRow;
import ar.edu.utn.frc.tup.p4.grading.usecase.RetentionPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit test for {@link RetentionSweeper} covering tarball and outbox purging,
 * per-batch transactions, and advisory lock concurrency (issues #398, #568).
 */
class RetentionSweeperTest {

    private static final Duration GRADING_WINDOW = Duration.ofDays(7);
    private static final Duration OUTBOX_WINDOW = Duration.ofDays(30);
    private static final Instant NOW = Instant.parse("2026-10-19T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static final class RecordingTransactionManager extends AbstractPlatformTransactionManager {

        private final List<String> events = new ArrayList<>();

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
            events.add("commit");
        }

        @Override
        protected void doRollback(final DefaultTransactionStatus status) {
            events.add("rollback");
        }
    }

    @Test
    @DisplayName("Purges tarballs and outbox messages within one cycle")
    void purgesTarballsAndOutboxMessages() {
        final GradingJobRepository repo = mock(GradingJobRepository.class);
        final RetentionPolicy policy = new RetentionPolicy(GRADING_WINDOW);
        final OutboxCleaner cleaner = mock(OutboxCleaner.class);
        final RetentionProperties props = new RetentionProperties(true, GRADING_WINDOW, OUTBOX_WINDOW, 1000L, 10);

        when(repo.tryAcquireRetentionLock(RetentionSweeper.RETENTION_LOCK_KEY)).thenReturn(true);
        final RetentionAnchorRow anchorRow = mock(RetentionAnchorRow.class);
        when(anchorRow.getJobId()).thenReturn(101L);
        when(anchorRow.getAnchorAt()).thenReturn(NOW.minus(Duration.ofDays(10)));
        when(repo.findTerminalForRetentionBackfill(10)).thenReturn(List.of(anchorRow));
        when(repo.markRetentionUntil(eq(101L), any(Instant.class))).thenReturn(1);
        when(repo.expireTarballs(NOW, 10)).thenReturn(3);

        final Instant expectedCutoff = NOW.minus(OUTBOX_WINDOW);
        when(cleaner.purgePublishedBefore(expectedCutoff, 10)).thenReturn(4);

        final RetentionSweeper sweeper = new RetentionSweeper(repo, policy, CLOCK, props, cleaner);
        sweeper.runCycle();

        verify(repo, times(2)).tryAcquireRetentionLock(RetentionSweeper.RETENTION_LOCK_KEY);
        verify(repo).findTerminalForRetentionBackfill(10);
        verify(repo).markRetentionUntil(eq(101L), eq(NOW.minus(Duration.ofDays(10)).plus(GRADING_WINDOW)));
        verify(repo).expireTarballs(NOW, 10);
        verify(cleaner).purgePublishedBefore(expectedCutoff, 10);
    }

    @Test
    @DisplayName("Drains outbox backlog across multiple batches with one bounded transaction per batch")
    void drainsOutboxBacklogInBatches() {
        final GradingJobRepository repo = mock(GradingJobRepository.class);
        final RetentionPolicy policy = new RetentionPolicy(GRADING_WINDOW);
        final OutboxCleaner cleaner = mock(OutboxCleaner.class);
        final RetentionProperties props = new RetentionProperties(true, GRADING_WINDOW, OUTBOX_WINDOW, 1000L, 5);
        final RecordingTransactionManager txManager = new RecordingTransactionManager();

        when(repo.tryAcquireRetentionLock(RetentionSweeper.RETENTION_LOCK_KEY)).thenReturn(true);
        when(repo.findTerminalForRetentionBackfill(5)).thenReturn(List.of());
        when(repo.expireTarballs(NOW, 5)).thenReturn(0);

        final Instant expectedCutoff = NOW.minus(OUTBOX_WINDOW);
        // First pass returns 5 (full batch), second pass returns 5 (full batch), third pass returns 2 (< batch size)
        when(cleaner.purgePublishedBefore(expectedCutoff, 5))
                .thenReturn(5)
                .thenReturn(5)
                .thenReturn(2);

        final RetentionSweeper sweeper = new RetentionSweeper(repo, policy, CLOCK, props, cleaner, txManager);
        sweeper.runCycle();

        verify(cleaner, times(3)).purgePublishedBefore(expectedCutoff, 5);
        // 1 grading batch + 3 outbox batches = 4 separate bounded transactions
        assertThat(txManager.events).containsExactly(
                "begin", "commit",
                "begin", "commit",
                "begin", "commit",
                "begin", "commit");
    }

    @Test
    @DisplayName("Skips cycle when another replica holds the retention advisory lock")
    void skipsCycleWhenAdvisoryLockIsNotAcquired() {
        final GradingJobRepository repo = mock(GradingJobRepository.class);
        final RetentionPolicy policy = new RetentionPolicy(GRADING_WINDOW);
        final OutboxCleaner cleaner = mock(OutboxCleaner.class);
        final RetentionProperties props = new RetentionProperties(true, GRADING_WINDOW, OUTBOX_WINDOW, 1000L, 10);
        final RecordingTransactionManager txManager = new RecordingTransactionManager();

        when(repo.tryAcquireRetentionLock(RetentionSweeper.RETENTION_LOCK_KEY)).thenReturn(false);

        final RetentionSweeper sweeper = new RetentionSweeper(repo, policy, CLOCK, props, cleaner, txManager);
        sweeper.runCycle();

        verify(repo).tryAcquireRetentionLock(RetentionSweeper.RETENTION_LOCK_KEY);
        verify(repo, never()).findTerminalForRetentionBackfill(anyInt());
        verify(repo, never()).markRetentionUntil(anyLong(), any());
        verify(repo, never()).expireTarballs(any(), anyInt());
        verify(cleaner, never()).purgePublishedBefore(any(), anyInt());
        assertThat(txManager.events).containsExactly("begin", "commit");
    }

    @Test
    @DisplayName("Stops outbox purge when advisory lock is lost between batches")
    void stopsOutboxPurgeWhenAdvisoryLockLostBetweenBatches() {
        final GradingJobRepository repo = mock(GradingJobRepository.class);
        final RetentionPolicy policy = new RetentionPolicy(GRADING_WINDOW);
        final OutboxCleaner cleaner = mock(OutboxCleaner.class);
        final RetentionProperties props = new RetentionProperties(true, GRADING_WINDOW, OUTBOX_WINDOW, 1000L, 5);

        when(repo.tryAcquireRetentionLock(RetentionSweeper.RETENTION_LOCK_KEY))
                .thenReturn(true)
                .thenReturn(false);
        when(repo.findTerminalForRetentionBackfill(5)).thenReturn(List.of());
        when(repo.expireTarballs(NOW, 5)).thenReturn(0);

        final RetentionSweeper sweeper = new RetentionSweeper(repo, policy, CLOCK, props, cleaner);
        sweeper.runCycle();

        verify(repo, times(2)).tryAcquireRetentionLock(RetentionSweeper.RETENTION_LOCK_KEY);
        verify(cleaner, never()).purgePublishedBefore(any(), anyInt());
    }

    @Test
    @DisplayName("Throws IllegalStateException when findTerminalForRetentionBackfill returns null")
    void throwsWhenBackfillReturnsNull() {
        final GradingJobRepository repo = mock(GradingJobRepository.class);
        final RetentionPolicy policy = new RetentionPolicy(GRADING_WINDOW);
        final OutboxCleaner cleaner = mock(OutboxCleaner.class);
        final RetentionProperties props = new RetentionProperties(true, GRADING_WINDOW, OUTBOX_WINDOW, 1000L, 10);

        when(repo.tryAcquireRetentionLock(RetentionSweeper.RETENTION_LOCK_KEY)).thenReturn(true);
        when(repo.findTerminalForRetentionBackfill(10)).thenReturn(null);

        final RetentionSweeper sweeper = new RetentionSweeper(repo, policy, CLOCK, props, cleaner);

        assertThatThrownBy(sweeper::runCycle)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("findTerminalForRetentionBackfill must never return null");

        verify(cleaner, never()).purgePublishedBefore(any(), anyInt());
    }

    @Test
    @DisplayName("Validates constructor null arguments")
    void validatesConstructorArguments() {
        final GradingJobRepository repo = mock(GradingJobRepository.class);
        final RetentionPolicy policy = new RetentionPolicy(GRADING_WINDOW);
        final OutboxCleaner cleaner = mock(OutboxCleaner.class);
        final RetentionProperties props = new RetentionProperties(true, GRADING_WINDOW, OUTBOX_WINDOW, 1000L, 10);
        final RecordingTransactionManager txManager = new RecordingTransactionManager();

        assertThatThrownBy(() -> new RetentionSweeper(null, policy, CLOCK, props, cleaner))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("gradingJobRepository");

        assertThatThrownBy(() -> new RetentionSweeper(repo, null, CLOCK, props, cleaner))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("retentionPolicy");

        assertThatThrownBy(() -> new RetentionSweeper(repo, policy, null, props, cleaner))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("timeSource");

        assertThatThrownBy(() -> new RetentionSweeper(repo, policy, CLOCK, null, cleaner))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("properties");

        assertThatThrownBy(() -> new RetentionSweeper(repo, policy, CLOCK, props, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("outboxCleaner");

        assertThatThrownBy(() -> new RetentionSweeper(repo, policy, CLOCK, props, cleaner, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("transactionManager");

        assertThat(new RetentionSweeper(repo, policy, CLOCK, props, cleaner, txManager)).isNotNull();
    }
}
