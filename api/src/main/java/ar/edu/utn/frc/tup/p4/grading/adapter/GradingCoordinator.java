package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PendingGradingJobs;
import ar.edu.utn.frc.tup.p4.grading.usecase.PendingJobStep;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The grading coordinator loop. A cycle lists pending jobs and runs the
 * PENDING step (HU-2.3-T3) on each one in its own transaction, so its
 * DISPATCHED state is committed before the next job starts (issue #259).
 *
 * <p>Off by default, behind {@code app.grading.coordinator.enabled}.
 */
@Component
@ConditionalOnProperty(name = "app.grading.coordinator.enabled", havingValue = "true")
public class GradingCoordinator {

    /** Maximum number of full batches drained in a single scheduled invocation. */
    public static final int MAX_BATCHES_PER_CYCLE = 10;

    /** Class logger. */
    private static final Logger LOG = LoggerFactory.getLogger(GradingCoordinator.class);

    /** Read port for the pending jobs. */
    private final PendingGradingJobs pendingJobs;

    /** The step run for each claimed job. */
    private final PendingJobStep step;

    /** Opens the listing transaction and one transaction per job. */
    private final TransactionTemplate transactions;

    /** Maximum number of jobs read per cycle. */
    private final int batchSize;

    /**
     * Creates the coordinator using strongly typed configuration properties.
     *
     * @param pendingGradingJobs the read port for the pending jobs
     * @param pendingJobStep the step run for each claimed job
     * @param transactionManager opens the per-job transactions
     * @param properties coordinator configuration properties
     */
    @Autowired
    public GradingCoordinator(
            final PendingGradingJobs pendingGradingJobs,
            final PendingJobStep pendingJobStep,
            final PlatformTransactionManager transactionManager,
            final GradingCoordinatorProperties properties) {
        this.pendingJobs = Objects.requireNonNull(pendingGradingJobs, "pendingGradingJobs");
        this.step = Objects.requireNonNull(pendingJobStep, "pendingJobStep");
        this.transactions = new TransactionTemplate(
                Objects.requireNonNull(transactionManager, "transactionManager"));
        Objects.requireNonNull(properties, "properties");
        this.batchSize = properties.batchSize();
    }

    /**
     * Creates the coordinator with an explicit batch size.
     *
     * @param pendingGradingJobs the read port for the pending jobs
     * @param pendingJobStep the step run for each claimed job
     * @param transactionManager opens the per-job transactions
     * @param configuredBatchSize the maximum number of jobs read per cycle
     */
    public GradingCoordinator(
            final PendingGradingJobs pendingGradingJobs,
            final PendingJobStep pendingJobStep,
            final PlatformTransactionManager transactionManager,
            final int configuredBatchSize) {
        this(pendingGradingJobs, pendingJobStep, transactionManager,
                new GradingCoordinatorProperties(
                        GradingCoordinatorProperties.DEFAULT_FIXED_DELAY_MS,
                        configuredBatchSize,
                        GradingCoordinatorProperties.DEFAULT_DISPATCHED_TIMEOUT_CHECK_ENABLED,
                        GradingCoordinatorProperties.DEFAULT_DISPATCHED_TIMEOUT_MINUTES,
                        GradingCoordinatorProperties.DEFAULT_DISPATCHED_BATCH_SIZE,
                        GradingCoordinatorProperties.DEFAULT_DISPATCHED_SWEEP_DELAY_MS,
                        GradingCoordinatorProperties.DEFAULT_RUNNING_TIMEOUT_MARGIN_SECONDS,
                        GradingCoordinatorProperties.DEFAULT_RUNNING_SWEEP_DELAY_MS,
                        GradingCoordinatorProperties.DEFAULT_RUNNING_TIMEOUT_CHECK_ENABLED,
                        GradingCoordinatorProperties.DEFAULT_RUNNING_BATCH_SIZE));
    }

    /**
     * Runs one cycle, draining consecutive full batches up to
     * {@link #MAX_BATCHES_PER_CYCLE} without waiting for the next scheduled delay.
     * Claim and processing share one transaction on purpose: the row lock is the
     * lease against a double dispatch (issue 306).
     *
     * @throws IllegalStateException if the port returns a null batch
     */
    @Scheduled(fixedDelayString = "${app.grading.coordinator.fixed-delay-ms:5000}")
    public void runCycle() {
        for (int batchIndex = 0; batchIndex < MAX_BATCHES_PER_CYCLE; batchIndex++) {
            if (!runSingleBatch()) {
                return;
            }
        }
    }

    private boolean runSingleBatch() {
        final List<GradingJob> pending = transactions.execute(status -> pendingJobs.fetchPending(batchSize));
        if (pending == null) {
            throw new IllegalStateException("PendingGradingJobs.fetchPending must never return null");
        }
        if (pending.isEmpty()) {
            LOG.debug("Grading coordinator cycle saw 0 pending job(s)");
            return false;
        }
        LOG.info("Grading coordinator cycle saw {} pending job(s)", pending.size());
        for (final GradingJob listed : pending) {
            // Re-claimed by id and listed attempt counters: the listing locks
            // are gone, so a retry counted since then (this cycle or another
            // coordinator's) must not be taken again from this stale list.
            try {
                transactions.executeWithoutResult(status -> pendingJobs.claim(listed.getJobId(), listed.getRetryCount(),
                    listed.getDispatchRetryCount()).ifPresent(this::processKeepingItsWrites));
            } catch (final RuntimeException ex) {
                LOG.error("Job {} failed during coordinator transaction; it stays as it was", listed.getJobId(), ex);
            }
        }
        return pending.size() >= batchSize;
    }

    // Step exceptions are logged here; writes that must survive a failure
    // (such as CI dispatches) commit in their own transactions (#551).
    private void processKeepingItsWrites(final GradingJob job) {
        try {
            step.process(job);
        } catch (final RuntimeException ex) {
            LOG.error("Job {} failed in the PENDING step; it stays as it was", job.getJobId(), ex);
        }
    }
}
