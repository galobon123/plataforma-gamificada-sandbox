package ar.edu.utn.frc.tup.p4.runner.suite;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * The only owner of the reader of a child's results and of the pipe it reads. Whoever creates it closes it, once, in a
 * {@code finally}: {@link #close()} cancels the reader and closes the pipe, is idempotent and never throws, so every
 * way out of a run (normal, timeout, failure, interruption, a reader that throws) releases both through one path.
 */
final class ResultsReader implements AutoCloseable {

    /** Where the runner reports why it did not trust a reader. */
    private static final System.Logger LOG = System.getLogger(ResultsReader.class.getName());

    /** The reading task. */
    private final CompletableFuture<SuiteEvents.Verified> future;
    /** The pipe the task is blocked on. */
    private final Closeable stream;
    /** Whether the release already happened. */
    private final AtomicBoolean closed = new AtomicBoolean();

    /**
     * Starts reading in a daemon thread, from the first byte the child writes.
     *
     * @param pipe     the pipe from the child; owned by the reader from now on
     * @param key      the key of the run
     * @param maxBytes maximum size of the stream
     * @param maxLines maximum number of lines
     * @return the reader
     */
    static ResultsReader start(InputStream pipe, byte[] key, long maxBytes, int maxLines) {
        return new ResultsReader(pipe, () -> SuiteEvents.readVerified(pipe, key, maxBytes, maxLines), runnable -> {
            Thread reader = new Thread(runnable, "suite-results-reader");
            reader.setDaemon(true);
            reader.start();
        });
    }

    /**
     * Creates a reader. If the task cannot be started the pipe is closed before the failure propagates, so the pipe
     * never stays open without an owner.
     *
     * @param pipe     the pipe the task reads; owned by the reader from now on
     * @param task     what reads and verifies the pipe
     * @param executor where the task runs
     */
    ResultsReader(Closeable pipe, Supplier<SuiteEvents.Verified> task, Executor executor) {
        this.stream = pipe;
        try {
            this.future = CompletableFuture.supplyAsync(task, executor);
        } catch (RuntimeException | Error e) {
            closeQuietly();
            throw e;
        }
    }

    /**
     * Waits for the verified result. A reader that does not end, fails or was already released is the same as a
     * tampered stream (nothing to trust) and is released at once.
     *
     * @param graceMillis how long to wait
     * @return the verified events, or a rejection
     */
    SuiteEvents.Verified await(long graceMillis) {
        try {
            return future.get(graceMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            LOG.log(System.Logger.Level.WARNING, "The reader of the results stream failed", e.getCause());
        } catch (TimeoutException e) {
            LOG.log(System.Logger.Level.WARNING, "The reader of the results stream did not end within {0} ms", graceMillis);
        } catch (CancellationException e) {
            LOG.log(System.Logger.Level.DEBUG, "The reader of the results stream was already released");
        }
        close();
        return SuiteEvents.Verified.rejected(SuiteEvents.Rejection.READER_UNAVAILABLE);
    }

    /** Cancels the reader and closes the pipe the first time it is called; later calls do nothing. */
    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            future.cancel(true);
            closeQuietly();
        }
    }

    private void closeQuietly() {
        try {
            stream.close();
        } catch (IOException e) {
            LOG.log(System.Logger.Level.DEBUG, "Closing the results stream failed", e);
        }
    }
}
