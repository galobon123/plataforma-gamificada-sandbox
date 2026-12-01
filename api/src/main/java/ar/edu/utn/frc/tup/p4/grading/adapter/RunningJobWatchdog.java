package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.RunningGradingJobs;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobRunningTimeoutStep;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Watchdog loop for timed-out RUNNING grading jobs (HU-2.4-T2).
 * Periodically claims stale running jobs that have exceeded the timeout
 * and runs {@link JobRunningTimeoutStep} on each, transitioning them to TIMED_OUT.
 *
 * <p>Off by default, behind {@code app.grading.coordinator.enabled} and
 * {@code app.grading.coordinator.running-timeout-check-enabled}.
 */
@Component
@ConditionalOnProperty(name = "app.grading.coordinator.enabled", havingValue = "true")
@ConditionalOnProperty(name = "app.grading.coordinator.running-timeout-check-enabled", havingValue = "true", matchIfMissing = true)
public class RunningJobWatchdog {

    /** Class logger. */
    private static final Logger LOG = LoggerFactory.getLogger(RunningJobWatchdog.class);

    /** Read port for the stale running jobs. */
    private final RunningGradingJobs runningJobs;

    /** The step run for each claimed stale job. */
    private final JobRunningTimeoutStep step;

    /** Time source for the threshold calculation. */
    private final Clock clock;

    /** Safety margin in seconds added to the job limit. */
    private final int marginSeconds;

    /** Maximum number of jobs read per sweep. */
    private final int batchSize;

    /**
     * Creates the watchdog using strongly typed configuration properties.
     *
     * @param runningGradingJobs read port for stale running jobs
     * @param jobRunningTimeoutStep step run for each claimed stale job
     * @param timeSource time source for threshold calculation
     * @param properties coordinator and watchdog configuration properties
     */
    @Autowired
    public RunningJobWatchdog(
            final RunningGradingJobs runningGradingJobs,
            final JobRunningTimeoutStep jobRunningTimeoutStep,
            final Clock timeSource,
            final GradingCoordinatorProperties properties) {
        this.runningJobs = Objects.requireNonNull(runningGradingJobs, "runningGradingJobs");
        this.step = Objects.requireNonNull(jobRunningTimeoutStep, "jobRunningTimeoutStep");
        this.clock = Objects.requireNonNull(timeSource, "timeSource");
        Objects.requireNonNull(properties, "properties");
        this.marginSeconds = properties.runningTimeoutMarginSeconds();
        this.batchSize = properties.runningBatchSize();
    }

    /**
     * Creates the watchdog with an explicit safety margin.
     *
     * @param runningGradingJobs read port for stale running jobs
     * @param jobRunningTimeoutStep step run for each claimed stale job
     * @param timeSource time source for threshold calculation
     * @param configuredMarginSeconds safety margin in seconds
     */
    public RunningJobWatchdog(
            final RunningGradingJobs runningGradingJobs,
            final JobRunningTimeoutStep jobRunningTimeoutStep,
            final Clock timeSource,
            final int configuredMarginSeconds) {
        this(runningGradingJobs, jobRunningTimeoutStep, timeSource,
                new GradingCoordinatorProperties(
                        GradingCoordinatorProperties.DEFAULT_FIXED_DELAY_MS,
                        GradingCoordinatorProperties.DEFAULT_BATCH_SIZE,
                        GradingCoordinatorProperties.DEFAULT_DISPATCHED_TIMEOUT_CHECK_ENABLED,
                        GradingCoordinatorProperties.DEFAULT_DISPATCHED_TIMEOUT_MINUTES,
                        GradingCoordinatorProperties.DEFAULT_DISPATCHED_BATCH_SIZE,
                        GradingCoordinatorProperties.DEFAULT_DISPATCHED_SWEEP_DELAY_MS,
                        configuredMarginSeconds,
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
    @Scheduled(fixedDelayString = "${app.grading.coordinator.running-sweep-delay-ms:60000}")
    public void sweepStaleRunning() {
        final Instant now = clock.instant();
        final List<GradingJob> stale = runningJobs.fetchStaleRunning(now, marginSeconds, batchSize);
        if (stale == null) {
            throw new IllegalStateException("RunningGradingJobs.fetchStaleRunning must never return null");
        }
        if (stale.isEmpty()) {
            LOG.debug("Running job watchdog sweep saw 0 stale job(s)");
        } else {
            LOG.info("Running job watchdog sweep saw {} stale job(s)", stale.size());
        }
        for (final GradingJob job : stale) {
            try {
                step.process(job);
            } catch (final RuntimeException ex) {
                LOG.error("Job {} failed in the running timeout step; it stays as it was", job.getJobId(), ex);
            }
        }
    }
}
