package ar.edu.utn.frc.tup.p4.sqlops.adapter.runner;

import ar.edu.utn.frc.tup.p4.agent.run.DockerEngine;
import ar.edu.utn.frc.tup.p4.agent.run.SqlContainerExecutor;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationResult;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationInput;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperation;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlExecutionLimits;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlJson;
import ar.edu.utn.frc.tup.p4.sqlops.adapter.SqlOperationProperties;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlOperationStore;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlWorkRecord;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Separate-process SQL worker; only this process receives Docker-proxy access. */
@Component
@ConditionalOnProperty(name = "app.sql.worker-enabled", havingValue = "true")
public class SqlWorker {
    /** Operation ids, leases and failure classes only; never material, answers or report bodies. */
    private static final Logger LOG = LoggerFactory.getLogger(SqlWorker.class);
    /** Lease exceeds the 35-second container budget (30 s work cap + 5 s JVM) plus RunnerContainer's 30-second kill allowance. */
    private static final Duration LEASE = Duration.ofSeconds(90);
    /** Scheduler interval in milliseconds. */
    private static final int TICK_MS = 250;
    /** Probe and orphan sweep backoff. */
    private static final int MAINTENANCE_SECONDS = 30;
    /** Heartbeats of workers that died without retiring are kept this long for diagnosis, then deleted. */
    private static final Duration HEARTBEAT_RETENTION = Duration.ofMinutes(10);
    /** Converts the age of the oldest queued operation to seconds. */
    private static final double MILLIS_PER_SECOND = 1000.0;
    /** Maximum worker cleanup wait. */
    private static final int SHUTDOWN_SECONDS = 35;
    /** Canary statement budget. */
    private static final int PROBE_STATEMENT_MS = 3000;
    /** Canary dataset budget. */
    private static final int PROBE_DATASET_MS = 6000;
    /** Canary total budget. */
    private static final int PROBE_WORK_MS = 10_000;
    /** Canary cells bound. */
    private static final int PROBE_CELLS = 10;
    /** Canary value bound. */
    private static final int PROBE_VALUE_CHARS = 100;
    /** Queue port. */
    private final SqlOperationStore store;
    /** Deployment settings. */
    private final SqlOperationProperties properties;
    /** Docker lifecycle handles, never passed into the exercise container. */
    private final DockerEngine engine;
    /** Supervised execution adapter. */
    private final SqlContainerExecutor executor;
    /** Bounded active work. */
    private final Map<UUID, Running> running = new ConcurrentHashMap<>();
    /** Worker threads. */
    private final ExecutorService threads;
    /** Metrics without identity or SQL labels. */
    private final MeterRegistry meters;
    /** Process capability identity. */
    private final UUID worker = UUID.randomUUID();
    /** A successful isolated canary is required before advertising capability. */
    private volatile boolean ready;
    /** Set once shutdown starts; no new work is claimed afterwards. */
    private volatile boolean closing;
    /** Backoff for a missing image or daemon. */
    private Instant nextProbe = Instant.MIN;
    /** Keeps an unchanged canary failure from repeating in the log. */
    private final ProbeFailureLog probeFailures = new ProbeFailureLog();
    /** Next SQL-only orphan cleanup. */
    private Instant nextCleanup = Instant.MIN;

    /** Local cancellation and fencing handle.
     * @param lease current generation
     * @param task cancellable execution
     * @param started whether a thread began execution
     */
    private record Running(UUID lease, FutureTask<Void> task, AtomicBoolean started) {
    }

    /** Creates the opt-in worker and connects only this process to Docker.
     * @param persistence durable queue
     * @param settings worker settings
     * @param registry metrics
     * @param docker isolated lifecycle client
     * @param runner supervised SQL adapter
     */
    public SqlWorker(SqlOperationStore persistence, SqlOperationProperties settings, MeterRegistry registry,
            DockerEngine docker, SqlContainerExecutor runner) {
        store = persistence;
        properties = settings;
        meters = registry;
        engine = docker;
        executor = runner;
        threads = Executors.newFixedThreadPool(settings.concurrency());
        meters.gauge("sandbox.sql.running", running, Map::size);
        meters.gauge("sandbox.sql.queued", store, queue -> queue.count(SqlWorkRecord.State.QUEUED));
        meters.gauge("sandbox.sql.failed", store, queue -> queue.count(SqlWorkRecord.State.FAILED));
        // A queue that only grows older (work admitted for an image no live worker runs, every worker not ready)
        // is visible here before anyone reads the table.
        meters.gauge("sandbox.sql.oldest_queued_seconds", store, queue -> queue.oldestQueued()
                .map(oldest -> Duration.between(oldest, Instant.now()).toMillis() / MILLIS_PER_SECOND).orElse(0.0));
    }

    /** Claims work, renews capability and observes durable cancellation; never executes SQL itself. */
    @Scheduled(fixedDelay = TICK_MS)
    public void tick() {
        if (closing) {
            return;
        }
        Instant now = Instant.now();
        store.recover(now, properties.maxAttempts());
        observeCancellation();
        if (!ready && !probeCapability(now)) {
            return;
        }
        store.heartbeat(worker, properties.image(), now);
        if (!now.isBefore(nextCleanup)) {
            nextCleanup = now.plusSeconds(MAINTENANCE_SECONDS);
            try {
                meters.counter("sandbox.sql.orphans_removed").increment(SqlContainerExecutor.cleanOrphans(engine, now));
            } catch (RuntimeException unavailable) {
                meters.counter("sandbox.sql.cleanup_failed").increment();
                LOG.warn("SQL orphan sweep failed: {}", cause(unavailable));
            }
            meters.counter("sandbox.sql.heartbeats_pruned").increment(store.prune(now.minus(HEARTBEAT_RETENTION)));
        }
        while (running.size() < properties.concurrency()) {
            UUID lease = UUID.randomUUID();
            var claimed = store.claim(lease, now.plus(LEASE), properties.image(), running.keySet());
            if (claimed.isEmpty()) {
                break;
            }
            SqlWorkRecord work = claimed.orElseThrow();
            start(work, lease);
        }
    }

    // Runs the canary when it is due and says whether the worker may advertise its capability.
    private boolean probeCapability(Instant now) {
        if (now.isBefore(nextProbe)) {
            return false;
        }
        nextProbe = now.plusSeconds(MAINTENANCE_SECONDS);
        try {
            SqlOperationResult.Status status = executor.execute(probe(), properties.image()).status();
            ready = status == SqlOperationResult.Status.COMPLETED;
            if (!ready) {
                reportProbeFailure("reported " + status, now);
            }
        } catch (ar.edu.utn.frc.tup.p4.agent.run.RunException | RuntimeException unavailable) {
            ready = false;
            reportProbeFailure("failed: " + DockerAccessDiagnosis.describe(unavailable, System.getenv("DOCKER_HOST")), now);
        }
        if (ready) {
            probeFailures.recovered();
        }
        if (!ready) {
            meters.counter("sandbox.sql.probe_failed").increment();
            return false;
        }
        LOG.info("SQL canary passed on image {}; worker {} advertises capability", properties.image(), worker);
        return true;
    }

    // The same unchanged reason is written at WARN once and then as a reminder, not every 30 seconds;
    // sandbox.sql.probe_failed still counts every attempt.
    private void reportProbeFailure(String reason, Instant now) {
        if (probeFailures.shouldWarn(reason, now)) {
            LOG.warn("SQL canary on image {} {}; capability withheld, probing every {} s "
                    + "(an unchanged failure is repeated here every {} min)", properties.image(), reason,
                    MAINTENANCE_SECONDS, ProbeFailureLog.REMINDER.toMinutes());
        } else {
            LOG.debug("SQL canary on image {} {}; capability withheld, unchanged", properties.image(), reason);
        }
    }

    private void observeCancellation() {
        running.forEach((id, active) -> {
            if (!store.holds(id, active.lease())) {
                LOG.info("SQL operation {} no longer held by lease {}; stopping its container", id, active.lease());
                stop(active);
                if (!active.started().get()) {
                    running.remove(id, active);
                }
            }
        });
    }

    private void stop(Running active) {
        active.task().cancel(true);
        if (active.started().get()) {
            try {
                SqlContainerExecutor.cancel(engine, active.lease());
            } catch (RuntimeException unavailable) {
                meters.counter("sandbox.sql.cancel_failed").increment();
                LOG.warn("SQL container of lease {} could not be force-removed: {}", active.lease(), cause(unavailable));
            }
        }
    }
    private void start(SqlWorkRecord work, UUID lease) {
        AtomicBoolean started = new AtomicBoolean();
        FutureTask<Void> task = new FutureTask<>(() -> {
            started.set(true);
            execute(work);
            return null;
        });
        running.put(work.id(), new Running(lease, task, started));
        threads.execute(task);
    }

    private void execute(SqlWorkRecord work) {
        long started = System.nanoTime();
        String outcome = "infra_error";
        try {
            SqlOperationResult result = executor.execute(work.input(), work.image(), work.lease());
            if (result.status() == SqlOperationResult.Status.INFRA_ERROR) {
                ready = false;
                LOG.warn("SQL operation {} lease {} attempt {}/{}: the runner reported INFRA_ERROR; worker re-probes",
                        work.id(), work.lease(), work.attempts(), properties.maxAttempts());
                store.fail(work.id(), work.lease(), properties.maxAttempts());
            } else if (store.complete(work.id(), work.lease(), result)) {
                outcome = result.status().name().toLowerCase(java.util.Locale.ROOT);
            } else {
                // Cancelled, recovered or re-claimed meanwhile: the late result is discarded, not an infra failure.
                outcome = "fenced";
                LOG.info("SQL operation {} lease {}: late {} report discarded, the lease is no longer current",
                        work.id(), work.lease(), result.status());
            }
        } catch (ar.edu.utn.frc.tup.p4.agent.run.RunException | RuntimeException failed) {
            if (Thread.currentThread().isInterrupted()) {
                // Shutdown or cancellation, not an infrastructure failure: the attempt is not counted.
                store.release(work.id(), work.lease());
            } else {
                ready = false;
                LOG.warn("SQL operation {} lease {} attempt {}/{} failed on infrastructure: {}; worker re-probes",
                        work.id(), work.lease(), work.attempts(), properties.maxAttempts(), cause(failed));
                store.fail(work.id(), work.lease(), properties.maxAttempts());
            }
        } finally {
            running.computeIfPresent(work.id(), (id, active) -> active.lease().equals(work.lease()) ? null : active);
            meters.counter("sandbox.sql.executions", "outcome",
                    Thread.currentThread().isInterrupted() ? "cancelled" : outcome).increment();
            meters.timer("sandbox.sql.duration", "operation", work.input().operation().name())
                    .record(Duration.ofNanos(System.nanoTime() - started));
        }
    }

    // RunException messages are fixed text written by the agent; any other exception may quote data it was
    // reading (a report, a row), so only its class is logged.
    private static String cause(Exception failure) {
        return failure instanceof ar.edu.utn.frc.tup.p4.agent.run.RunException
                ? failure.getMessage() : failure.getClass().getSimpleName();
    }

    private static SqlOperationInput probe() {
        var material = SqlJson.MAPPER.valueToTree(Map.of("kind", "QUERY", "schema", "CREATE TABLE capability_probe(id INT)",
                "datasets", java.util.List.of(Map.of("id", "visible", "seed", "INSERT INTO capability_probe VALUES(1)")),
                "reference", "SELECT id FROM capability_probe"));
        return new SqlOperationInput(1, UUID.randomUUID(), SqlOperation.CERTIFY, SqlJson.digest(material.toString()),
                SqlJson.digest("probe"), "capability-probe", SqlOperationInput.ENGINE_VERSION, material, null,
                new SqlExecutionLimits(PROBE_STATEMENT_MS, PROBE_DATASET_MS, PROBE_WORK_MS, 1, PROBE_CELLS, PROBE_VALUE_CHARS));
    }

    /** Withdraws capability at once and stops active work so RunnerContainer's finally removes the containers;
     * interrupted operations are released back to the queue without counting an attempt, or recovered by lease expiry if the store is down.
     */
    @PreDestroy
    public void close() {
        closing = true;
        ready = false;
        try {
            store.retire(worker);
        } catch (RuntimeException unavailable) {
            meters.counter("sandbox.sql.retire_failed").increment();
            LOG.warn("SQL worker {} could not withdraw its heartbeat; capability lapses after the TTL: {}",
                    worker, cause(unavailable));
        }
        running.values().forEach(this::stop);
        threads.shutdownNow();
        boolean interrupted = Thread.interrupted();
        try {
            threads.awaitTermination(SHUTDOWN_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException stopped) {
            interrupted = true;
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
