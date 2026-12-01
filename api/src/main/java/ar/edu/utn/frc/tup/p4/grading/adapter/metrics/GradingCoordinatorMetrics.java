package ar.edu.utn.frc.tup.p4.grading.adapter.metrics;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobStateCount;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchMetrics;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DownloadFailures;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Micrometer metrics for the grading coordinator (HU-2.3-T6, Issue #404, Issue #558).
 * Registers job state gauges, the oldest pending and dispatched age gauges,
 * a download failure counter, dispatch metrics, result metrics and job latency timers.
 */
@Component
@SuppressWarnings({"PMD.GodClass", "PMD.AvoidDuplicateLiterals"})
public class GradingCoordinatorMetrics implements DownloadFailures, DispatchMetrics {

    /** Name of the timer metric measuring job queue wait latency. */
    public static final String QUEUE_DURATION_METRIC = "grading.jobs.queue.duration";

    /** Name of the timer metric measuring job execution run latency. */
    public static final String EXECUTION_DURATION_METRIC = "grading.jobs.execution.duration";

    /** Name of the counter metric measuring dispatch attempts by destination kind and outcome. */
    public static final String DISPATCH_ATTEMPTS_METRIC = "grading.dispatch.attempts";

    /** Name of the counter metric measuring exhausted dispatch retries by destination kind. */
    public static final String DISPATCH_EXHAUSTED_METRIC = "grading.dispatch.exhausted";

    /** Name of the counter metric measuring redispatches between CI backends. */
    public static final String REDISPATCH_METRIC = "grading.redispatch";

    /** Name of the counter metric measuring grading results by destination kind, status and cause. */
    public static final String RESULTS_METRIC = "grading.results";

    /** Metric tag key for destination kind. */
    public static final String TAG_KIND = "kind";

    /** Metric tag key for dispatch outcome. */
    public static final String TAG_OUTCOME = "outcome";

    /** Metric tag key for source CI backend in redispatch. */
    public static final String TAG_FROM = "from";

    /** Metric tag key for destination CI backend in redispatch. */
    public static final String TAG_TO = "to";

    /** Metric tag key for execution status. */
    public static final String TAG_STATUS = "status";

    /** Metric tag key for agent failure cause code. */
    public static final String TAG_CAUSE = "cause";

    /** Description for the queue duration timer metric. */
    private static final String QUEUE_DURATION_DESC = "Time spent by a grading job waiting in queue";

    /** Description for the execution duration timer metric. */
    private static final String EXECUTION_DURATION_DESC = "Execution duration of a grading job from claim to completion";

    /** Percentiles published for latency timers. */
    private static final double[] LATENCY_PERCENTILES = {0.5, 0.95, 0.99};

    /** Closed set of agent result cause codes (Issue #558). */
    private static final Set<String> ALLOWED_RESULT_CAUSES = Set.of(
            "results_missing",
            "results_not_regular_file",
            "results_too_large",
            "results_unreadable",
            "results_invalid",
            "result_too_large",
            "invalid_result_limit",
            "runner_failed",
            "download_failed",
            "tests_archive_rejected",
            "source_archive_rejected",
            "run_folder_unavailable",
            "runner_unavailable",
            "result_not_delivered",
            "manifest_rejected",
            "internal_error",
            "service_runner_unavailable",
            "service_process_survived",
            "wall_clock_exceeded",
            "none"
    );

    /** Default service level objective histogram boundaries for job latencies (Issue #404, Issue #558). */
    static final Duration[] LATENCY_SLO_BUCKETS = {
            Duration.ofMillis(100),
            Duration.ofMillis(500),
            Duration.ofSeconds(1),
            Duration.ofSeconds(2),
            Duration.ofSeconds(5),
            Duration.ofSeconds(10),
            Duration.ofSeconds(30),
            Duration.ofSeconds(60),
            Duration.ofSeconds(120),
            Duration.ofSeconds(300),
            Duration.ofSeconds(600)
    };

    /** Pre-registered terminal status tags for Prometheus exposition. */
    private static final List<String> TERMINAL_STATUS_TAGS = List.of(
            "COMPLETED", "TIMEOUT", "MEMORY_LIMIT", "INTERNAL_ERROR"
    );

    /** Cache duration for grouped state counts (2 seconds). */
    private static final Duration CACHE_TTL = Duration.ofSeconds(2);

    /** Logger instance for observability warnings. */
    private static final Logger LOG = LoggerFactory.getLogger(GradingCoordinatorMetrics.class);

    /** Repository used to query grading job counts and creation times. */
    private final GradingJobRepository repository;

    /** Meter registry used to register and record metrics. */
    private final MeterRegistry meterRegistry;

    /** Time source injected for deterministic age and latency calculations. */
    private final Clock clock;

    /** Counter for tracking download failures. */
    private final Counter downloadFailuresCounter;

    /** Cached snapshot of job state counts. Initialized to empty map. */
    private Map<String, Long> cachedJobCounts = Map.of();

    /** Timestamp of the last job state count query attempt. */
    private Instant lastJobCountsFetchTime;

    /** Flag indicating whether the last job state count query failed. */
    private boolean lastJobCountsFetchFailed;

    /** Cached snapshot of the oldest pending job creation timestamp. */
    private Optional<Instant> cachedOldestPendingCreatedAt = Optional.empty();

    /** Timestamp of the last oldest pending job query attempt. */
    private Instant lastOldestPendingFetchTime;

    /** Flag indicating whether the last oldest pending job query failed. */
    private boolean lastOldestPendingFetchFailed;

    /** Cached oldest dispatch instant of jobs still DISPATCHED (issue #564). */
    private final CachedOldestInstant oldestDispatched;

    /**
     * Pre-created queue duration timers mapped by status tag. Concurrent because this
     * singleton is shared across coordinator threads and the tag set is open-ended: an
     * unexpected status registers a new timer on first use (issue #597 review).
     */
    private final Map<String, Timer> queueDurationTimers = new ConcurrentHashMap<>();

    /**
     * Pre-created execution duration timers mapped by status tag. Concurrent for the same
     * reason as {@link #queueDurationTimers}.
     */
    private final Map<String, Timer> executionDurationTimers = new ConcurrentHashMap<>();

    /**
     * Initializes the metrics adapter, registers Micrometer gauges and pre-creates latency timers.
     *
     * @param gradingJobRepository repository to fetch job counts and creation timestamps
     * @param registry meter registry where gauges and timers will be published
     * @param timeSource clock used to calculate job age and latency
     */
    public GradingCoordinatorMetrics(final GradingJobRepository gradingJobRepository,
                                     final MeterRegistry registry,
                                     final Clock timeSource) {
        this.repository = Objects.requireNonNull(gradingJobRepository, "gradingJobRepository");
        this.meterRegistry = Objects.requireNonNull(registry, "registry");
        this.clock = Objects.requireNonNull(timeSource, "timeSource");

        for (GradingJobState state : GradingJobState.values()) {
            Gauge.builder("grading.jobs", () -> getJobCount(state))
                    .tag("state", state.name())
                    .description("Number of grading jobs in state")
                    .register(meterRegistry);
        }

        Gauge.builder("grading.jobs.oldest.pending.age.seconds", this, GradingCoordinatorMetrics::getOldestPendingAgeSeconds)
                .description("Age in seconds of the oldest pending grading job")
                .register(meterRegistry);

        this.oldestDispatched = new CachedOldestInstant(repository::findOldestDispatchedAt, clock, CACHE_TTL,
                "dispatched");
        Gauge.builder("grading.jobs.oldest.dispatched.age.seconds", this,
                        GradingCoordinatorMetrics::getOldestDispatchedAgeSeconds)
                .description("Seconds since the dispatch of the oldest job still waiting for its CI run")
                .register(meterRegistry);

        this.downloadFailuresCounter = Counter.builder("grading.download.failures")
                .description("Number of grading job download failures")
                .register(meterRegistry);

        for (String status : TERMINAL_STATUS_TAGS) {
            queueDurationTimers.put(status, buildTimer(QUEUE_DURATION_METRIC, QUEUE_DURATION_DESC, status));
            executionDurationTimers.put(status, buildTimer(EXECUTION_DURATION_METRIC, EXECUTION_DURATION_DESC, status));
        }
    }

    private Timer buildTimer(final String name, final String description, final String status) {
        return Timer.builder(name)
                .description(description)
                .tag(TAG_STATUS, status)
                .publishPercentiles(LATENCY_PERCENTILES)
                .serviceLevelObjectives(LATENCY_SLO_BUCKETS)
                .register(meterRegistry);
    }

    /**
     * Records the queue wait duration for a job that reached a terminal state.
     *
     * @param duration time spent waiting in queue (between created_at and claimed_at)
     * @param terminalStatus public terminal execution status (COMPLETED, TIMEOUT, MEMORY_LIMIT, INTERNAL_ERROR)
     */
    public void recordQueueDuration(final Duration duration, final String terminalStatus) {
        if (duration == null) {
            return;
        }
        final Duration clamped = duration.isNegative() ? Duration.ZERO : duration;
        final String statusTag = normalizeStatus(terminalStatus);
        queueDurationTimers
                .computeIfAbsent(statusTag, tag -> buildTimer(QUEUE_DURATION_METRIC, QUEUE_DURATION_DESC, tag))
                .record(clamped);
    }

    /**
     * Records the execution run duration for a job that completed or failed.
     *
     * @param duration active execution time (between claimed_at and completed_at)
     * @param terminalStatus public terminal execution status (COMPLETED, TIMEOUT, MEMORY_LIMIT, INTERNAL_ERROR)
     */
    public void recordExecutionDuration(final Duration duration, final String terminalStatus) {
        if (duration == null) {
            return;
        }
        final Duration clamped = duration.isNegative() ? Duration.ZERO : duration;
        final String statusTag = normalizeStatus(terminalStatus);
        executionDurationTimers
                .computeIfAbsent(statusTag, tag -> buildTimer(EXECUTION_DURATION_METRIC, EXECUTION_DURATION_DESC, tag))
                .record(clamped);
    }

    /**
     * Records queue duration and execution duration in one call given the lifecycle timestamps.
     *
     * @param createdAt when the job was accepted
     * @param claimedAt when the job was claimed by a runner
     * @param terminalStatus public execution status
     */
    public void recordJobLatency(final Instant createdAt, final Instant claimedAt, final String terminalStatus) {
        if (createdAt == null || claimedAt == null) {
            return;
        }
        final Instant completedAt = clock.instant();
        final Duration queueDuration = Duration.between(createdAt, claimedAt);
        final Duration executionDuration = Duration.between(claimedAt, completedAt);
        recordQueueDuration(queueDuration, terminalStatus);
        recordExecutionDuration(executionDuration, terminalStatus);
    }

    private static String normalizeStatus(final String status) {
        if (status == null || status.isBlank()) {
            return "UNKNOWN";
        }
        return status.trim();
    }

    /** {@inheritDoc} */
    @Override
    public void recordAttempt(final PipelineTargetKind kind, final String outcome) {
        final String kindTag = kind != null ? kind.name() : "UNKNOWN";
        final String outcomeTag = outcome != null && !outcome.isBlank() ? outcome.trim() : "unknown";
        Counter.builder(DISPATCH_ATTEMPTS_METRIC)
                .description("Number of dispatch attempts by destination kind and outcome")
                .tag(TAG_KIND, kindTag)
                .tag(TAG_OUTCOME, outcomeTag)
                .register(meterRegistry)
                .increment();
    }

    /** {@inheritDoc} */
    @Override
    public void recordExhausted(final PipelineTargetKind kind) {
        final String kindTag = kind != null ? kind.name() : "UNKNOWN";
        Counter.builder(DISPATCH_EXHAUSTED_METRIC)
                .description("Number of grading jobs that exhausted dispatch retries by destination kind")
                .tag(TAG_KIND, kindTag)
                .register(meterRegistry)
                .increment();
    }

    /** {@inheritDoc} */
    @Override
    public void recordRedispatch(final PipelineTargetKind from, final PipelineTargetKind to) {
        final String fromTag = from != null ? from.name() : "UNKNOWN";
        final String toTag = to != null ? to.name() : "UNKNOWN";
        Counter.builder(REDISPATCH_METRIC)
                .description("Number of grading jobs redispatched from one CI kind to another")
                .tag(TAG_FROM, fromTag)
                .tag(TAG_TO, toTag)
                .register(meterRegistry)
                .increment();
    }

    /**
     * Records a grading job result by executor destination kind, status and agent failure cause code.
     *
     * @param executorKind destination CI that executed the job
     * @param status public execution status
     * @param cause agent failure cause code
     */
    public void recordResult(final String executorKind, final String status, final String cause) {
        final String kindTag = executorKind != null && !executorKind.isBlank() ? executorKind.trim() : "UNKNOWN";
        final String statusTag = status != null && !status.isBlank() ? status.trim() : "UNKNOWN";
        final String causeTag = normalizeCause(cause);
        Counter.builder(RESULTS_METRIC)
                .description("Number of grading job results by destination kind, status and cause")
                .tag(TAG_KIND, kindTag)
                .tag(TAG_STATUS, statusTag)
                .tag(TAG_CAUSE, causeTag)
                .register(meterRegistry)
                .increment();
    }

    private static String normalizeCause(final String cause) {
        if (cause == null || cause.isBlank() || "none".equalsIgnoreCase(cause)) {
            return "none";
        }
        final String trimmed = cause.trim().toLowerCase(Locale.ROOT);
        return ALLOWED_RESULT_CAUSES.contains(trimmed) ? trimmed : "unknown";
    }

    /**
     * Value supplier for the {@code grading.jobs} gauge per state.
     *
     * @param state the state to query
     * @return number of jobs in that state, or NaN if database query fails
     */
    public double getJobCount(final GradingJobState state) {
        Optional<Map<String, Long>> countsOpt = getOrRefreshJobCounts();
        if (countsOpt.isEmpty()) {
            return Double.NaN;
        }
        Long count = countsOpt.get().get(state.name());
        return count != null ? count.doubleValue() : 0.0;
    }

    private synchronized Optional<Map<String, Long>> getOrRefreshJobCounts() {
        Instant now = clock.instant();
        if (lastJobCountsFetchTime != null
                && Duration.between(lastJobCountsFetchTime, now).compareTo(CACHE_TTL) < 0) {
            if (lastJobCountsFetchFailed) {
                return Optional.empty();
            }
            return Optional.of(cachedJobCounts);
        }
        this.lastJobCountsFetchTime = now;
        Optional<Map<String, Long>> fetchedOpt = fetchJobCounts();
        if (fetchedOpt.isPresent()) {
            Map<String, Long> fetched = fetchedOpt.get();
            this.cachedJobCounts = fetched;
            this.lastJobCountsFetchFailed = false;
            return Optional.of(fetched);
        } else {
            this.lastJobCountsFetchFailed = true;
            return Optional.empty();
        }
    }

    private Optional<Map<String, Long>> fetchJobCounts() {
        try {
            List<GradingJobStateCount> counts = repository.countJobsByState();
            Map<String, Long> map = new HashMap<>();
            for (GradingJobStateCount c : counts) {
                if (c.state() != null) {
                    map.put(c.state().toUpperCase(Locale.ROOT), c.count());
                }
            }
            return Optional.of(Map.copyOf(map));
        } catch (Exception ex) {
            LOG.warn("Failed to query grading job state counts: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Value supplier for the {@code grading.jobs.oldest.pending.age.seconds} gauge.
     *
     * @return age in seconds of the oldest PENDING job, 0 if none, NaN on failure
     */
    public double getOldestPendingAgeSeconds() {
        Optional<Optional<Instant>> oldestOpt = getOrRefreshOldestPendingCreatedAt();
        if (oldestOpt.isEmpty()) {
            return Double.NaN;
        }
        Optional<Instant> oldest = oldestOpt.get();
        if (oldest.isEmpty()) {
            return 0.0;
        }
        Duration age = Duration.between(oldest.get(), clock.instant());
        long seconds = age.getSeconds();
        return seconds < 0 ? 0.0 : (double) seconds;
    }

    /**
     * Value supplier for the {@code grading.jobs.oldest.dispatched.age.seconds}
     * gauge (issue #564): how long the DISPATCHED watchdog has been waiting.
     *
     * @return seconds since the oldest DISPATCHED job's dispatch, 0 if none,
     *         NaN on failure
     */
    public double getOldestDispatchedAgeSeconds() {
        return oldestDispatched.ageSeconds();
    }

    private synchronized Optional<Optional<Instant>> getOrRefreshOldestPendingCreatedAt() {
        Instant now = clock.instant();
        if (lastOldestPendingFetchTime != null
                && Duration.between(lastOldestPendingFetchTime, now).compareTo(CACHE_TTL) < 0) {
            if (lastOldestPendingFetchFailed) {
                return Optional.empty();
            }
            return Optional.of(cachedOldestPendingCreatedAt);
        }
        this.lastOldestPendingFetchTime = now;
        Optional<Optional<Instant>> fetchedOpt = fetchOldestPendingCreatedAt();
        if (fetchedOpt.isPresent()) {
            Optional<Instant> fetched = fetchedOpt.get();
            this.cachedOldestPendingCreatedAt = fetched;
            this.lastOldestPendingFetchFailed = false;
            return Optional.of(fetched);
        } else {
            this.lastOldestPendingFetchFailed = true;
            return Optional.empty();
        }
    }

    private Optional<Optional<Instant>> fetchOldestPendingCreatedAt() {
        try {
            return Optional.of(repository.findOldestPendingCreatedAt());
        } catch (Exception ex) {
            LOG.warn("Failed to query oldest pending grading job age: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Records a download failure for the grading coordinator (HU-2.3-T6).
     * If a transaction is active, the increment is deferred until after commit
     * to avoid overcounting when the transaction rolls back (issue #495).
     */
    @Override
    public void recordFailure() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            downloadFailuresCounter.increment();
                        }
                    });
        } else {
            this.downloadFailuresCounter.increment();
        }
    }
}
