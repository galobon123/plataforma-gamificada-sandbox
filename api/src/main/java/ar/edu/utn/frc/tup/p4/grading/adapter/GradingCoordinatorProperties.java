package ar.edu.utn.frc.tup.p4.grading.adapter;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Strongly typed and validated coordinator properties.
 *
 * @param fixedDelayMs delay between cycles (ms)
 * @param batchSize pending jobs per cycle
 * @param dispatchedTimeoutCheckEnabled watchdog active flag
 * @param dispatchedTimeoutMinutes timeout in minutes
 * @param dispatchedBatchSize dispatched jobs per sweep
 * @param dispatchedSweepDelayMs delay between sweeps (ms)
 * @param runningTimeoutMarginSeconds margin in seconds
 * @param runningSweepDelayMs delay between sweeps (ms)
 * @param runningTimeoutCheckEnabled running watchdog active flag
 * @param runningBatchSize running jobs per sweep
 */
@ConfigurationProperties(prefix = "app.grading.coordinator")
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
public record GradingCoordinatorProperties(
        @DefaultValue("5000") long fixedDelayMs,
        @DefaultValue("10") int batchSize,
        @DefaultValue("true") boolean dispatchedTimeoutCheckEnabled,
        @DefaultValue("15") int dispatchedTimeoutMinutes,
        @DefaultValue("100") int dispatchedBatchSize,
        @DefaultValue("60000") long dispatchedSweepDelayMs,
        @DefaultValue("120") int runningTimeoutMarginSeconds,
        @DefaultValue("60000") long runningSweepDelayMs,
        @DefaultValue("true") boolean runningTimeoutCheckEnabled,
        @DefaultValue("100") int runningBatchSize) {

    /** Default fixed delay between coordinator cycles (5000 ms). */
    public static final long DEFAULT_FIXED_DELAY_MS = 5000L;

    /** Default coordinator batch size (10). */
    public static final int DEFAULT_BATCH_SIZE = 10;

    /** Default dispatched timeout check switch (true). */
    public static final boolean DEFAULT_DISPATCHED_TIMEOUT_CHECK_ENABLED = true;

    /** Default dispatched timeout in minutes (15): covers the GitHub Actions queue (issue #564). */
    public static final int DEFAULT_DISPATCHED_TIMEOUT_MINUTES = 15;

    /** Default dispatched sweep batch size (100). */
    public static final int DEFAULT_DISPATCHED_BATCH_SIZE = 100;

    /** Default delay between dispatched watchdog sweeps (60000 ms). */
    public static final long DEFAULT_DISPATCHED_SWEEP_DELAY_MS = 60000L;

    /** Default running timeout margin in seconds (120). */
    public static final int DEFAULT_RUNNING_TIMEOUT_MARGIN_SECONDS = 120;

    /** Default delay between running watchdog sweeps (60000 ms). */
    public static final long DEFAULT_RUNNING_SWEEP_DELAY_MS = 60000L;

    /** Smallest allowed batch size for pending coordinator. */
    private static final int MIN_BATCH_SIZE = 1;

    /** Smallest allowed dispatched timeout in minutes. */
    private static final int MIN_DISPATCHED_TIMEOUT_MINUTES = 1;

    /** Smallest allowed dispatched batch size. */
    private static final int MIN_DISPATCHED_BATCH_SIZE = 1;

    /** Default running timeout check switch (true). */
    public static final boolean DEFAULT_RUNNING_TIMEOUT_CHECK_ENABLED = true;

    /** Default running sweep batch size (100). */
    public static final int DEFAULT_RUNNING_BATCH_SIZE = 100;

    /** Smallest allowed running margin in seconds. */
    private static final int MIN_RUNNING_TIMEOUT_MARGIN_SECONDS = 0;

    /** Smallest allowed running batch size. */
    private static final int MIN_RUNNING_BATCH_SIZE = 1;

    /** Suffix used in validation messages. */
    private static final String GOT = ", got ";

    /**
     * Compact constructor validating limits and delays.
     */
    public GradingCoordinatorProperties {
        if (batchSize < MIN_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "app.grading.coordinator.batch-size must be at least "
                            + MIN_BATCH_SIZE + GOT + batchSize);
        }
        if (dispatchedTimeoutMinutes < MIN_DISPATCHED_TIMEOUT_MINUTES) {
            throw new IllegalArgumentException(
                    "app.grading.coordinator.dispatched-timeout-minutes must be at least "
                            + MIN_DISPATCHED_TIMEOUT_MINUTES + GOT + dispatchedTimeoutMinutes);
        }
        if (dispatchedBatchSize < MIN_DISPATCHED_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "app.grading.coordinator.dispatched-batch-size must be at least "
                            + MIN_DISPATCHED_BATCH_SIZE + GOT + dispatchedBatchSize);
        }
        if (runningTimeoutMarginSeconds < MIN_RUNNING_TIMEOUT_MARGIN_SECONDS) {
            throw new IllegalArgumentException(
                    "app.grading.coordinator.running-timeout-margin-seconds must be at least "
                            + MIN_RUNNING_TIMEOUT_MARGIN_SECONDS + GOT + runningTimeoutMarginSeconds);
        }
        if (runningBatchSize < MIN_RUNNING_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "app.grading.coordinator.running-batch-size must be at least "
                            + MIN_RUNNING_BATCH_SIZE + GOT + runningBatchSize);
        }
        if (fixedDelayMs <= 0) {
            throw new IllegalArgumentException(
                    "app.grading.coordinator.fixed-delay-ms must be positive" + GOT + fixedDelayMs);
        }
        if (dispatchedSweepDelayMs <= 0) {
            throw new IllegalArgumentException(
                    "app.grading.coordinator.dispatched-sweep-delay-ms must be positive"
                            + GOT + dispatchedSweepDelayMs);
        }
        if (runningSweepDelayMs <= 0) {
            throw new IllegalArgumentException(
                    "app.grading.coordinator.running-sweep-delay-ms must be positive"
                            + GOT + runningSweepDelayMs);
        }
    }
}
