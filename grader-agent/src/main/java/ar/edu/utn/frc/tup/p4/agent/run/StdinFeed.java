package ar.edu.utn.frc.tup.p4.agent.run;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The stdin of the container as an in-memory stream that tells when the docker
 * client asked for the end of it, that is, when every byte reached the socket.
 * The container sees the end of file when the attach connection is closed.
 */
final class StdinFeed extends InputStream {

    /** The bytes to send. */
    private final ByteArrayInputStream source;
    /** Opens once the consumer reached the end. */
    private final CountDownLatch drained = new CountDownLatch(1);

    /**
     * Creates the feed.
     *
     * @param bytes what the container reads on stdin
     */
    StdinFeed(byte[] bytes) {
        this.source = new ByteArrayInputStream(bytes);
    }

    @Override
    public int read() {
        int value = source.read();
        if (value < 0) {
            drained.countDown();
        }
        return value;
    }

    @Override
    public int read(byte[] target, int offset, int length) {
        int count = source.read(target, offset, length);
        if (count < 0) {
            drained.countDown();
        }
        return count;
    }

    @Override
    public void close() {
        // Nothing to release: the bytes are in memory.
        drained.countDown();
    }

    @Override
    public int available() {
        return source.available();
    }

    /**
     * Waits for the consumer to reach the end.
     *
     * @param timeout longest wait
     * @return true if everything was handed to the socket
     * @throws InterruptedException if the thread is interrupted
     */
    boolean awaitDrained(Duration timeout) throws InterruptedException {
        return drained.await(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }
}
