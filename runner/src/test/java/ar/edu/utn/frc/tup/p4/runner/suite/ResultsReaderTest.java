package ar.edu.utn.frc.tup.p4.runner.suite;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

/** Deterministic tests of the single owner of the results reader and the pipe it reads: no processes, no /proc. */
@SuppressWarnings("PMD.CommentSize")
class ResultsReaderTest {

    private static final long MAX_BYTES = 1024 * 1024;
    private static final int MAX_LINES = 100;
    private static final long GRACE_MILLIS = 100;

    private final byte[] key = SuiteEvents.newKey();

    /** A pipe whose reads block until it is closed or fed, and that counts the closes it receives. */
    private static final class FakePipe extends InputStream {

        private final CountDownLatch released = new CountDownLatch(1);
        private final AtomicInteger closes = new AtomicInteger();
        private final byte[] content;
        private int position;
        private final boolean blocksAtEnd;

        FakePipe(byte[] content, boolean blocksAtEnd) {
            this.content = content;
            this.blocksAtEnd = blocksAtEnd;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) == -1 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] target, int offset, int length) throws IOException {
            if (position < content.length) {
                int count = Math.min(length, content.length - position);
                System.arraycopy(content, position, target, offset, count);
                position += count;
                return count;
            }
            if (!blocksAtEnd) {
                return -1;
            }
            try {
                released.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            }
            return -1;
        }

        @Override
        public void close() {
            closes.incrementAndGet();
            released.countDown();
        }

        int closes() {
            return closes.get();
        }
    }

    private byte[] stream(SuiteEvents.Event... events) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        SuiteEvents.Writer writer = new SuiteEvents.Writer(out, key);
        for (SuiteEvents.Event event : events) {
            writer.write(event);
        }
        return out.toByteArray();
    }

    private ResultsReader reading(FakePipe pipe) {
        return new ResultsReader(pipe, () -> SuiteEvents.readVerified(pipe, key, MAX_BYTES, MAX_LINES),
                ResultsReaderTest::onNewThread);
    }

    private static void onNewThread(Runnable task) {
        Thread thread = new Thread(task, "test-results-reader");
        thread.setDaemon(true);
        thread.start();
    }

    @Test
    void theNormalPathReturnsTheVerifiedEventsAndReleasesThePipeExactlyOnce() throws IOException {
        FakePipe pipe = new FakePipe(stream(new SuiteEvents.Discovered("a.B", "m"), new SuiteEvents.Finished()), false);

        try (ResultsReader reader = reading(pipe)) {
            SuiteEvents.Verified verified = reader.await(GRACE_MILLIS);

            assertThat(verified.rejection()).isEqualTo(SuiteEvents.Rejection.NONE);
            assertThat(verified.events()).hasSize(2);
        }

        assertThat(pipe.closes()).isEqualTo(1);
    }

    @Test
    void aReaderThatDoesNotEndIsRejectedAndTheClosedPipeUnblocksIt() {
        FakePipe pipe = new FakePipe(new byte[0], true);

        try (ResultsReader reader = reading(pipe)) {
            SuiteEvents.Verified verified = reader.await(GRACE_MILLIS);

            assertThat(verified.rejection()).isEqualTo(SuiteEvents.Rejection.READER_UNAVAILABLE);
            assertThat(verified.events()).isEmpty();
            assertThat(pipe.closes()).as("closed by the timeout path").isEqualTo(1);
        }

        assertThat(pipe.closes()).as("not closed again by close()").isEqualTo(1);
    }

    @Test
    void aTaskThatThrowsARuntimeExceptionIsRejectedAndThePipeIsStillClosed() {
        FakePipe pipe = new FakePipe(new byte[0], true);
        ResultsReader reader = new ResultsReader(pipe, () -> {
            throw new IllegalStateException("boom");
        }, ResultsReaderTest::onNewThread);

        SuiteEvents.Verified verified = reader.await(GRACE_MILLIS);
        reader.close();

        assertThat(verified.rejection()).isEqualTo(SuiteEvents.Rejection.READER_UNAVAILABLE);
        assertThat(pipe.closes()).isEqualTo(1);
    }

    @Test
    void closeBeforeAwaitReleasesThePipeAndAwaitThenReportsTheReaderUnavailable() {
        FakePipe pipe = new FakePipe(new byte[0], true);
        ResultsReader reader = reading(pipe);

        reader.close();
        SuiteEvents.Verified verified = reader.await(GRACE_MILLIS);

        assertThat(verified.rejection()).isEqualTo(SuiteEvents.Rejection.READER_UNAVAILABLE);
        assertThat(pipe.closes()).isEqualTo(1);
    }

    @Test
    void closeIsIdempotentAndNeverThrowsEvenIfThePipeFailsToClose() {
        AtomicInteger attempts = new AtomicInteger();
        InputStream failing = new InputStream() {
            @Override
            public int read() {
                return -1;
            }

            @Override
            public void close() throws IOException {
                attempts.incrementAndGet();
                throw new IOException("cannot close");
            }
        };
        ResultsReader reader = new ResultsReader(failing, () -> SuiteEvents.Verified.rejected(SuiteEvents.Rejection.NONE),
                ResultsReaderTest::onNewThread);

        reader.close();
        reader.close();
        reader.close();

        assertThat(attempts.get()).isEqualTo(1);
    }

    @Test
    void ifTheReadingTaskCannotEvenBeStartedThePipeIsClosedAndTheFailurePropagates() {
        FakePipe pipe = new FakePipe(new byte[0], true);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new ResultsReader(pipe,
                () -> SuiteEvents.Verified.rejected(SuiteEvents.Rejection.NONE), task -> {
                    throw new RejectedExecutionException("no thread");
                })).isInstanceOf(RejectedExecutionException.class);

        assertThat(pipe.closes()).isEqualTo(1);
    }
}
