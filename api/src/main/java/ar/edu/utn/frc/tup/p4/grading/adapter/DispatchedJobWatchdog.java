package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchedGradingJobs;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobTimeoutStep;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

/**
 * Watchdog loop for timed-out DISPATCHED grading jobs (HU-2.4-T1, HU-2.4-T5).
 * Periodically lists stale dispatched jobs that have exceeded the timeout
 * and runs {@link JobTimeoutStep} on each, transitioning them to INFRA_FAILED.
 *
 * <p>Off by default, behind {@code app.grading.coordinator.enabled} and
 * {@code app.grading.coordinator.dispatched-timeout-check-enabled}.
 */
@Component
@ConditionalOnProperty(name = "app.grading.coordinator.enabled", havingValue = "true")
@ConditionalOnProperty(name = "app.grading.coordinator.dispatched-timeout-check-enabled", havingValue = "true", matchIfMissing = true)
public class DispatchedJobWatchdog {

    /** Class logger. */
    private static final Logger LOG = LoggerFactory.getLogger(DispatchedJobWatchdog.class);

    /** Read port for the stale dispatched jobs. */
    private final DispatchedGradingJobs dispatchedJobs;

    /** The step run for each listed stale job. */
    private final JobTimeoutStep step;

    /** Time source for the threshold calculation. */
    private final Clock clock;

    /** Timeout in minutes before a dispatched job is considered stale. */
    private final int timeoutMinutes;

    /** Maximum number of jobs read per sweep. */
    private final int batchSize;

    /**
     * Creates the watchdog using strongly typed configuration properties.
     *
     * @param dispatchedGradingJobs read port for stale dispatched jobs
     * @param jobTimeoutStep step run for each listed stale job
     * @param timeSource time source for threshold calculation
     * @param properties coordinator and watchdog configuration properties
     */
    @Autowired
    public DispatchedJobWatchdog(
            final DispatchedGradingJobs dispatchedGradingJobs,
            final JobTimeoutStep jobTimeoutStep,
            final Clock timeSource,
            final GradingCoordinatorProperties properties) {
        this.dispatchedJobs = Objects.requireNonNull(dispatchedGradingJobs, "dispatchedGradingJobs");
        this.step = Objects.requireNonNull(jobTimeoutStep, "jobTimeoutStep");
        this.clock = Objects.requireNonNull(timeSource, "timeSource");
        Objects.requireNonNull(properties, "properties");
        this.timeoutMinutes = properties.dispatchedTimeoutMinutes();
        this.batchSize = properties.dispatchedBatchSize();
    }

    /**
     * Creates the watchdog with explicit timeout and batch size.
     *
     * @param dispatchedGradingJobs read port for stale dispatched jobs
     * @param jobTimeoutStep step run for each listed stale job
     * @param timeSource time source for threshold calculation
     * @param configuredTimeoutMinutes timeout in minutes
     * @param configuredBatchSize maximum number of jobs read per sweep
     */
    public DispatchedJobWatchdog(
            final DispatchedGradingJobs dispatchedGradingJobs,
            final JobTimeoutStep jobTimeoutStep,
            final Clock timeSource,
            final int configuredTimeoutMinutes,
            final int configuredBatchSize) {
        this(dispatchedGradingJobs, jobTimeoutStep, timeSource,
                new GradingCoordinatorProperties(
                        GradingCoordinatorProperties.DEFAULT_FIXED_DELAY_MS,
                        GradingCoordinatorProperties.DEFAULT_BATCH_SIZE,
                        GradingCoordinatorProperties.DEFAULT_DISPATCHED_TIMEOUT_CHECK_ENABLED,
                        configuredTimeoutMinutes,
                        configuredBatchSize,
                        GradingCoordinatorProperties.DEFAULT_DISPATCHED_SWEEP_DELAY_MS,
                        GradingCoordinatorProperties.DEFAULT_RUNNING_TIMEOUT_MARGIN_SECONDS,
                        GradingCoordinatorProperties.DEFAULT_RUNNING_SWEEP_DELAY_MS,
                        GradingCoordinatorProperties.DEFAULT_RUNNING_TIMEOUT_CHECK_ENABLED,
                        GradingCoordinatorProperties.DEFAULT_RUNNING_BATCH_SIZE));
    }

    /**
     * Runs one sweep without an outer transaction so each job timeout update
     * commits independently before external calls.
     *
     * @throws IllegalStateException if the port returns a null batch
     */
    @Scheduled(fixedDelayString = "${app.grading.coordinator.dispatched-sweep-delay-ms:60000}")
    public void sweepStaleDispatched() {
        final Instant threshold = clock.instant().minus(timeoutMinutes, ChronoUnit.MINUTES);
        final List<GradingJob> stale = dispatchedJobs.fetchStaleDispatched(threshold, batchSize);
        if (stale == null) {
            throw new IllegalStateException("DispatchedGradingJobs.fetchStaleDispatched must never return null");
        }
        if (stale.isEmpty()) {
            LOG.debug("Dispatched job watchdog sweep saw 0 stale job(s)");
        } else {
            LOG.info("Dispatched job watchdog sweep saw {} stale job(s)", stale.size());
        }
        for (final GradingJob job : stale) {
            try {
                step.process(job);
            } catch (final RuntimeException ex) {
                LOG.error("Job {} failed in the timeout step; it stays as it was", job.getJobId(), ex);
            }
        }
    }
}
