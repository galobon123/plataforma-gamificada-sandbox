package ar.edu.utn.frc.tup.p4.sql.engine;

import ar.edu.utn.frc.tup.p4.sql.engine.SqlGuardException.Reason;

import com.sun.management.ThreadMXBean;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;


import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.management.ManagementFactory;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Runs the work of an execution inside a bounded pool and keeps it inside its
 * limits. A watchdog looks at every running execution many times per second:
 * past the timeout, or past the memory it may allocate, it cancels the running
 * statement and, if the statement does not stop, closes its database. A worker
 * that still does not come back is counted as a zombie; with too many of them
 * the guard refuses new work instead of piling more on a stuck service.
 *
 * <p>The pool and its waiting queue are bounded: when both are full the caller
 * is refused at once, so a burst of submissions can not grow the service
 * without limit.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass", "PMD.TooManyFields", "PMD.SignatureDeclareThrowsException",
        "PMD.PreserveStackTrace", "PMD.AvoidCatchingThrowable"})
public class SqlExecutionGuard {

    /**
     * Logger.
     */
    private static final Logger LOG = LoggerFactory.getLogger(SqlExecutionGuard.class);

    /**
     * Period of the watchdog, in milliseconds.
     */
    private static final long WATCHDOG_PERIOD_MS = 20;

    /**
     * Watchdog periods the caller waits beyond the last possible stop, so the watchdog acts first.
     */
    private static final int WATCHDOG_TICKS = 3;

    /**
     * Bytes in a megabyte.
     */
    private static final long MEGABYTE = 1024L * 1024L;

    /**
     * Extra wait of the caller after the last possible stop of the worker, in milliseconds.
     */
    private static final long CALLER_SLACK_MS = 500;

    /**
     * Number of kill graces after the cancel at which a worker is declared stuck.
     */
    private static final int GRACES_UNTIL_ZOMBIE = 2;

    /**
     * Seconds an idle thread that closes databases is kept.
     */
    private static final long KILLER_IDLE_SECONDS = 10;

    /**
     * Numbers of the worker threads.
     */
    private static final AtomicInteger THREAD_NUMBER = new AtomicInteger();

    /**
     * Settings.
     */
    private final SqlProperties properties;

    /**
     * Pool of workers with its bounded queue.
     */
    private final ThreadPoolExecutor workers;

    /**
     * Watchdog scheduler.
     */
    private final ScheduledExecutorService watchdog;

    /**
     * Threads that close the databases of the executions that did not stop, so that a close that blocks
     * never holds the watchdog.
     */
    private final ThreadPoolExecutor killers;

    /**
     * Executions that are running now.
     */
    private final Set<Execution> active = ConcurrentHashMap.newKeySet();

    /**
     * Workers declared stuck that have not returned yet.
     */
    private final AtomicInteger zombies = new AtomicInteger();

    /**
     * Allocation counter of threads, null when the JVM does not offer it.
     */
    private final ThreadMXBean allocation;

    /**
     * Meter registry.
     */
    private final MeterRegistry meters;

    /**
     * Timeouts counter.
     */
    private final Counter timeouts;

    /**
     * Refusals counter.
     */
    private final Counter rejections;

    /**
     * Creates the guard.
     * @param settings the limits
     * @param registry the optional meter registry
     */
    public SqlExecutionGuard(SqlProperties settings, MeterRegistry registry) {
        this.properties = settings;
        this.meters = registry == null ? new SimpleMeterRegistry() : registry;
        this.timeouts = meters.counter("sql.execution.timeout");
        this.rejections = meters.counter("sql.execution.rejected");
        meters.gauge("sql.execution.zombies", zombies);
        this.workers = new ThreadPoolExecutor(settings.poolSize(), settings.poolSize(), 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(Math.max(1, settings.queueCapacity())), SqlExecutionGuard::newWorker);
        this.watchdog = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "sql-watchdog");
            thread.setDaemon(true);
            return thread;
        });
        this.killers = new ThreadPoolExecutor(0, settings.poolSize() + settings.zombieLimit(), KILLER_IDLE_SECONDS,
                TimeUnit.SECONDS, new SynchronousQueue<>(), SqlExecutionGuard::newKiller);
        this.allocation = allocationCounter();
        watchdog.scheduleWithFixedDelay(this::inspect, WATCHDOG_PERIOD_MS, WATCHDOG_PERIOD_MS, TimeUnit.MILLISECONDS);
    }

    /**
     * Work run under the guard.
     * @param <T> the type of the result
     */
    @FunctionalInterface
    public interface Task<T> {

        /**
         * Runs the work.
         * @param handle where the work registers how it can be stopped
         * @return the result
         * @throws Exception when the work fails
         */
        T run(Handle handle) throws Exception;
    }

    /**
     * How the guard stops the work that is running.
     */
    public interface Handle {

        /**
         * Registers what cancels the statement that is running now; the guard calls it when
         * the execution has to stop. Registering again replaces the previous action.
         * @param cancelAction the cancellation of the current statement
         */
        void onCancel(Runnable cancelAction);

        /**
         * Registers what closes the database of the execution when cancelling the statement
         * is not enough.
         * @param killAction the hard stop
         */
        void onKill(Runnable killAction);
    }

    /**
     * Runs work inside the limits.
     * @param task the work
     * @param <T> the type of its result
     * @return what the work returned
     * @throws SqlGuardException when the guard refused or stopped the execution
     */
    public <T> T call(Task<T> task) {
        long started = System.nanoTime();
        if (zombies.get() >= properties.zombieLimit()) {
            throw refused(started);
        }
        Execution execution = new Execution();
        Future<T> future;
        try {
            future = workers.submit(() -> runWorker(task, execution));
        } catch (RejectedExecutionException full) {
            throw refused(started);
        }
        try {
            if (!execution.awaitStart(properties.queueWaitMs()) && future.cancel(false)) {
                throw refused(started);
            }
            T result = future.get(callerWaitMs(execution), TimeUnit.MILLISECONDS);
            record("ok", started);
            return result;
        } catch (TimeoutException late) {
            return failLate(future, execution, started);
        } catch (InterruptedException interrupted) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw refused(started);
        } catch (ExecutionException failed) {
            return rethrow(failed.getCause(), started);
        }
    }

    /**
     * Number of workers stuck beyond the kill grace.
     * @return the zombies
     */
    public int zombieCount() {
        return zombies.get();
    }

    /**
     * Stops the pool and the watchdog.
     */
    public void shutdown() {
        workers.shutdownNow();
        watchdog.shutdownNow();
        killers.shutdownNow();
    }

    // Milliseconds the caller waits for a worker that started: until its deadline plus the time the
    // watchdog needs to cancel it and close its database.
    private long callerWaitMs(Execution execution) {
        long untilDeadline = TimeUnit.NANOSECONDS.toMillis(execution.deadline() - System.nanoTime());
        return Math.max(1, untilDeadline + GRACES_UNTIL_ZOMBIE * properties.killGraceMs() + CALLER_SLACK_MS
                + WATCHDOG_TICKS * WATCHDOG_PERIOD_MS);
    }

    private static Thread newKiller(Runnable runnable) {
        Thread thread = new Thread(runnable, "sql-killer-" + THREAD_NUMBER.incrementAndGet());
        thread.setDaemon(true);
        return thread;
    }

    private static Thread newWorker(Runnable runnable) {
        Thread thread = new Thread(runnable, "sql-exec-" + THREAD_NUMBER.incrementAndGet());
        thread.setDaemon(true);
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        return thread;
    }

    private static ThreadMXBean allocationCounter() {
        try {
            if (ManagementFactory.getThreadMXBean() instanceof ThreadMXBean counter
                    && counter.isThreadAllocatedMemorySupported()) {
                counter.setThreadAllocatedMemoryEnabled(true);
                return counter;
            }
        } catch (UnsupportedOperationException | SecurityException unavailable) {
            LOG.warn("Per-thread allocation counters are unavailable; the SQL memory quota is off");
        }
        return null;
    }

    private <T> T runWorker(Task<T> task, Execution execution) throws Exception {
        execution.start(Thread.currentThread(), properties.timeoutMs(), allocatedBy(Thread.currentThread()));
        active.add(execution);
        try {
            T result = task.run(execution);
            if (execution.reason() != null) {
                throw new SqlGuardException(execution.reason());
            }
            return result;
        } catch (OutOfMemoryError exhausted) {
            execution.abort(Reason.MEMORY);
            throw new SqlGuardException(Reason.MEMORY);
        } catch (Exception failure) {
            Reason reason = execution.reason();
            if (reason != null) {
                throw new SqlGuardException(reason);
            }
            throw failure;
        } finally {
            active.remove(execution);
            if (execution.markReturned()) {
                zombies.decrementAndGet();
                adjustPool(-1);
            }
        }
    }

    private <T> T failLate(Future<T> future, Execution execution, long started) {
        boolean running = execution.hasStarted();
        future.cancel(running);
        if (!running) {
            throw refused(started);
        }
        Reason reason = execution.reason() == null ? Reason.TIMEOUT : execution.reason();
        execution.abort(reason);
        stopped(reason, started);
        throw new SqlGuardException(reason);
    }

    private <T> T rethrow(Throwable cause, long started) {
        if (cause instanceof SqlGuardException guard) {
            stopped(guard.reason(), started);
            throw guard;
        }
        record("error", started);
        if (cause instanceof RuntimeException runtime) {
            throw runtime;
        }
        throw new IllegalStateException("The SQL execution failed", cause);
    }

    private SqlGuardException refused(long started) {
        rejections.increment();
        record("rejected", started);
        return new SqlGuardException(Reason.BUSY);
    }

    private void stopped(Reason reason, long started) {
        if (reason == Reason.TIMEOUT) {
            timeouts.increment();
        }
        record(reason.name().toLowerCase(Locale.ROOT), started);
    }

    private void record(String outcome, long startedNanos) {
        Timer.builder("sql.execution.duration").tag("outcome", outcome).register(meters)
                .record(System.nanoTime() - startedNanos, TimeUnit.NANOSECONDS);
    }

    private long allocatedBy(Thread thread) {
        return allocation == null ? 0 : allocation.getThreadAllocatedBytes(thread.threadId());
    }

    private synchronized void adjustPool(int delta) {
        int size = properties.poolSize() + zombies.get();
        if (delta > 0) {
            workers.setMaximumPoolSize(size);
            workers.setCorePoolSize(size);
        } else {
            workers.setCorePoolSize(size);
            workers.setMaximumPoolSize(size);
        }
    }

    // One look of the watchdog at every running execution.
    private void inspect() {
        long now = System.nanoTime();
        long quota = properties.maxAllocationMb() * MEGABYTE;
        for (Execution execution : active) {
            try {
                inspect(execution, now, quota);
            } catch (Throwable failure) {
                LOG.warn("The SQL watchdog could not inspect an execution", failure);
            }
        }
    }

    private void inspect(Execution execution, long now, long quota) {
        if (!execution.hasStarted()) {
            return;
        }
        if (execution.reason() == null) {
            if (now > execution.deadline()) {
                execution.abort(Reason.TIMEOUT);
            } else if (allocation != null && allocatedBy(execution.thread()) - execution.baseline() > quota) {
                execution.abort(Reason.MEMORY);
            }
            return;
        }
        long sinceAbortMs = TimeUnit.NANOSECONDS.toMillis(now - execution.abortedAt());
        if (sinceAbortMs >= properties.killGraceMs()) {
            execution.kill(killers);
        }
        execution.interruptStuckKill(now, Math.max(properties.killGraceMs(), WATCHDOG_PERIOD_MS));
        if (sinceAbortMs >= GRACES_UNTIL_ZOMBIE * properties.killGraceMs() + CALLER_SLACK_MS
                && execution.markZombie()) {
            zombies.incrementAndGet();
            adjustPool(1);
            LOG.warn("A SQL execution did not stop after being cancelled and its database closed; zombies: {}",
                    zombies.get());
        }
    }

    /**
     * State of one execution, shared by the worker, the caller and the watchdog.
     */
    private static final class Execution implements Handle {

        /**
         * The worker thread, null until the work starts.
         */
        private volatile Thread worker;

        /**
         * Moment the execution must be over, in nanoseconds of the monotonic clock.
         */
        private volatile long deadlineNanos;

        /**
         * Bytes the worker had allocated when it started.
         */
        private volatile long baselineBytes;

        /**
         * Why the execution was aborted, null while it runs freely.
         */
        private final AtomicReference<Reason> abortReason = new AtomicReference<>();

        /**
         * Moment of the abort.
         */
        private volatile long abortedAtNanos;

        /**
         * Cancellation of the running statement.
         */
        private final AtomicReference<Runnable> cancelAction = new AtomicReference<>();

        /**
         * Hard stop of the database.
         */
        private final AtomicReference<Runnable> killAction = new AtomicReference<>();

        /**
         * The close of the database that is under way, null before it starts.
         */
        private volatile Future<?> killTask;

        /**
         * Moment the close started.
         */
        private volatile long killStartedNanos;

        /**
         * Whether the hard stop was already tried.
         */
        private volatile boolean killed;

        /**
         * Whether the worker was declared stuck.
         */
        private volatile boolean zombie;

        /**
         * Whether the worker came back.
         */
        private volatile boolean returned;

        /**
         * Opens when the worker starts the work.
         */
        private final CountDownLatch startedLatch = new CountDownLatch(1);

        boolean awaitStart(long maxMs) throws InterruptedException {
            return startedLatch.await(maxMs, TimeUnit.MILLISECONDS);
        }

        void start(Thread thread, long timeoutMs, long allocated) {
            this.deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            this.baselineBytes = allocated;
            this.worker = thread;
            startedLatch.countDown();
        }

        boolean hasStarted() {
            return worker != null;
        }

        Thread thread() {
            return worker;
        }

        long deadline() {
            return deadlineNanos;
        }

        long baseline() {
            return baselineBytes;
        }

        long abortedAt() {
            return abortedAtNanos;
        }

        Reason reason() {
            return abortReason.get();
        }

        void abort(Reason reason) {
            if (abortReason.compareAndSet(null, reason)) {
                abortedAtNanos = System.nanoTime();
                run(cancelAction.get());
            }
        }

        // Closes the database on a thread of its own: closing can block, and the watchdog must keep looking at
        // the other executions. A close that takes longer than the limit is interrupted by the next looks.
        void kill(ExecutorService closers) {
            if (!killed) {
                killed = true;
                killStartedNanos = System.nanoTime();
                try {
                    killTask = closers.submit(() -> run(killAction.get()));
                } catch (RejectedExecutionException busy) {
                    LOG.warn("Every thread that closes SQL databases is busy; a database stays open");
                }
            }
        }

        void interruptStuckKill(long now, long limitMs) {
            Future<?> task = killTask;
            if (task != null && !task.isDone() && TimeUnit.NANOSECONDS.toMillis(now - killStartedNanos) > limitMs) {
                task.cancel(true);
            }
        }

        boolean markZombie() {
            if (zombie || returned) {
                return false;
            }
            zombie = true;
            return true;
        }

        /**
         * Marks the worker as back.
         * @return true when it had been declared stuck, so the guard has to give its slot back
         */
        boolean markReturned() {
            returned = true;
            return zombie;
        }

        @Override
        public void onCancel(Runnable action) {
            cancelAction.set(action);
            if (abortReason.get() != null) {
                run(action);
            }
        }

        @Override
        public void onKill(Runnable action) {
            killAction.set(action);
        }

        private static void run(Runnable action) {
            if (action != null) {
                try {
                    action.run();
                } catch (Throwable ignored) {
                    LOG.debug("Stopping a SQL execution failed, the next stop will be tried");
                }
            }
        }
    }
}
