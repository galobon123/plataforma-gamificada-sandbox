package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.executions.domain.port.OutboxCleaner;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository.RetentionAnchorRow;
import ar.edu.utn.frc.tup.p4.grading.usecase.RetentionPolicy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Retention sweep for terminal grading jobs and published outbox messages
 * (HU-1.2-T6, issue #398, issue #568). One cycle stamps the retention deadline
 * of the terminal jobs still missing it, releases the tarballs of the jobs
 * whose window already closed, and purges published outbox messages older than
 * the outbox retention window, committing each batch in its own bounded
 * transaction while holding a PostgreSQL advisory lock so only a single replica
 * sweeps per cycle.
 *
 * <p>Off by default, behind {@code app.retention.enabled}.
 */
@Component
@ConditionalOnProperty(name = "app.retention.enabled", havingValue = "true")
public class RetentionSweeper {

    /** Advisory lock key ensuring a single replica executes the retention sweep per cycle (issue #568). */
    public static final long RETENTION_LOCK_KEY = 568_398_001L;

    /** Class logger. */
    private static final Logger LOG = LoggerFactory.getLogger(RetentionSweeper.class);

    /** No-op transaction manager used when constructed without an explicit transaction manager. */
    private static final PlatformTransactionManager NOOP_TX_MANAGER = new AbstractPlatformTransactionManager() {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(final Object transaction, final TransactionDefinition definition) {
            // No-op for unit tests or contexts without a transaction manager
        }

        @Override
        protected void doCommit(final DefaultTransactionStatus status) {
            // No-op for unit tests or contexts without a transaction manager
        }

        @Override
        protected void doRollback(final DefaultTransactionStatus status) {
            // No-op for unit tests or contexts without a transaction manager
        }
    };

    /** Repository carrying the two guarded writes and the advisory lock query. */
    private final GradingJobRepository repository;

    /** The retention window applied to each terminal job. */
    private final RetentionPolicy policy;

    /** Time source for the purge cutoff. */
    private final Clock clock;

    /** Rows stamped and purged per batch. */
    private final int batchSize;

    /** Retention window for published outbox messages. */
    private final Duration outboxDuration;

    /** Port for purging published outbox messages. */
    private final OutboxCleaner outboxCleaner;

    /** Executes each batch in its own bounded transaction (issue #568). */
    private final TransactionTemplate transactions;

    /**
     * Creates the sweeper with bounded batch transactions via {@link PlatformTransactionManager}
     * (issue #568).
     *
     * @param gradingJobRepository repository carrying the guarded writes
     * @param retentionPolicy the retention window applied per job
     * @param timeSource time source for the purge cutoff
     * @param properties retention configuration properties
     * @param outboxCleanerPort port for purging published outbox messages
     * @param transactionManager transaction manager for per-batch bounded commits
     */
    @Autowired(required = false)
    public RetentionSweeper(
            final GradingJobRepository gradingJobRepository,
            final RetentionPolicy retentionPolicy,
            final Clock timeSource,
            final RetentionProperties properties,
            final OutboxCleaner outboxCleanerPort,
            final PlatformTransactionManager transactionManager) {
        this.repository = Objects.requireNonNull(gradingJobRepository, "gradingJobRepository");
        this.policy = Objects.requireNonNull(retentionPolicy, "retentionPolicy");
        this.clock = Objects.requireNonNull(timeSource, "timeSource");
        Objects.requireNonNull(properties, "properties");
        this.batchSize = properties.batchSize();
        this.outboxDuration = properties.outboxDuration();
        this.outboxCleaner = Objects.requireNonNull(outboxCleanerPort, "outboxCleaner");
        this.transactions = new TransactionTemplate(
                Objects.requireNonNull(transactionManager, "transactionManager"));
    }

    /**
     * Creates the sweeper using strongly typed retention properties and outbox cleaner port.
     *
     * @param gradingJobRepository repository carrying the guarded writes
     * @param retentionPolicy the retention window applied per job
     * @param timeSource time source for the purge cutoff
     * @param properties retention configuration properties
     * @param outboxCleanerPort port for purging published outbox messages
     */
    @Autowired(required = false)
    public RetentionSweeper(
            final GradingJobRepository gradingJobRepository,
            final RetentionPolicy retentionPolicy,
            final Clock timeSource,
            final RetentionProperties properties,
            final OutboxCleaner outboxCleanerPort) {
        this(gradingJobRepository, retentionPolicy, timeSource, properties, outboxCleanerPort, NOOP_TX_MANAGER);
    }

    /**
     * Convenience constructor defaulting outboxCleaner to a no-op implementation.
     *
     * @param gradingJobRepository repository carrying the guarded writes
     * @param retentionPolicy the retention window applied per job
     * @param timeSource time source for the purge cutoff
     * @param properties retention configuration properties
     */
    public RetentionSweeper(
            final GradingJobRepository gradingJobRepository,
            final RetentionPolicy retentionPolicy,
            final Clock timeSource,
            final RetentionProperties properties) {
        this(gradingJobRepository, retentionPolicy, timeSource, properties, (cutoff, limit) -> 0, NOOP_TX_MANAGER);
    }

    /**
     * Runs one cycle across bounded per-batch transactions (issue #568): each batch
     * acquires the PostgreSQL advisory lock so only a single replica sweeps per cycle
     * and commits independently instead of holding a monolithic transaction over the
     * entire backlog.
     */
    @Scheduled(fixedDelayString = "${app.retention.fixed-delay-ms:3600000}")
    public void runCycle() {
        int stamped = 0;
        int purged = 0;
        boolean moreWork;
        do {
            final GradingBatchResult batch = transactions.execute(status -> runGradingBatch());
            if (batch == null || !batch.lockAcquired()) {
                LOG.debug("Retention sweep skipped: advisory lock held by another replica");
                return;
            }
            stamped += batch.stamped();
            purged += batch.purged();
            moreWork = batch.stamped() >= batchSize || batch.purged() >= batchSize;
        } while (moreWork);

        int purgedOutbox = 0;
        int purgedOutboxThisPass;
        final Instant outboxCutoff = clock.instant().minus(outboxDuration);
        do {
            final Integer outboxBatch = transactions.execute(status -> runOutboxBatch(outboxCutoff));
            if (outboxBatch == null || outboxBatch < 0) {
                LOG.debug("Retention sweep stopped during outbox purge: advisory lock held by another replica");
                return;
            }
            purgedOutboxThisPass = outboxBatch;
            purgedOutbox += purgedOutboxThisPass;
        } while (purgedOutboxThisPass >= batchSize);

        LOG.info("Retention sweep stamped {} job(s), released {} tarball pair(s) and purged {} outbox message(s)",
                stamped, purged, purgedOutbox);
    }

    private GradingBatchResult runGradingBatch() {
        if (!repository.tryAcquireRetentionLock(RETENTION_LOCK_KEY)) {
            return new GradingBatchResult(false, 0, 0);
        }
        final int stampedThisPass = backfillDeadlines();
        final int purgedThisPass = repository.expireTarballs(clock.instant(), batchSize);
        return new GradingBatchResult(true, stampedThisPass, purgedThisPass);
    }

    private int runOutboxBatch(final Instant outboxCutoff) {
        if (!repository.tryAcquireRetentionLock(RETENTION_LOCK_KEY)) {
            return -1;
        }
        return outboxCleaner.purgePublishedBefore(outboxCutoff, batchSize);
    }

    /**
     * Stamps the deadline of the terminal jobs still missing it, computed from
     * their anchor and the configured window.
     *
     * @return number of jobs stamped in this batch
     */
    private int backfillDeadlines() {
        final List<RetentionAnchorRow> terminal = repository.findTerminalForRetentionBackfill(batchSize);
        if (terminal == null) {
            throw new IllegalStateException("findTerminalForRetentionBackfill must never return null");
        }
        int stamped = 0;
        for (final RetentionAnchorRow row : terminal) {
            final Instant until = policy.retentionUntil(row.getAnchorAt());
            if (repository.markRetentionUntil(row.getJobId(), until) > 0) {
                stamped++;
            }
        }
        return stamped;
    }

    /**
     * Result of a single grading retention batch transaction.
     *
     * @param lockAcquired whether this transaction acquired the advisory lock
     * @param stamped number of jobs stamped with a retention deadline
     * @param purged number of jobs whose tarballs were released
     */
    private record GradingBatchResult(boolean lockAcquired, int stamped, int purged) {
    }
}
