package ar.edu.utn.frc.tup.p4.runner.suites;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Reads {@code suites.json}, the file the agent builds from the grading configuration of the professor and mounts
 * next to the student's code (HU-4.3). The format is {@code sandbox.runner.suites/v1}:
 *
 * <pre>
 * {"schema": "sandbox.runner.suites/v1",
 *  "suites": [{"id": "basicos", "classes": ["ej4.BasicTest"], "methods": ["optional"], "timeout_seconds": 30}]}
 * </pre>
 *
 * <p>The runner does not trust the file: it must be a regular file of bounded size (a link is not followed), a key it
 * does not know is an error at every level (a repeated key too), types are exact, and every format problem is reported as an
 * {@link InvalidSuitesException} that says what and where. A missing or unreadable file throws {@link java.io.IOException}
 * (an infrastructure issue), while an existing file that is not valid throws {@link InvalidSuitesException} (an agent error).
 */
@SuppressWarnings("PMD.CommentSize")
public final class SuitesFile {

    /** Version of the format, the value of the {@code schema} key. */
    public static final String SCHEMA = "sandbox.runner.suites/v1";

    /** Most suites in a file. */
    public static final int MAX_SUITES = 100;

    /** Most seconds a suite may be given. */
    public static final long MAX_TIMEOUT_SECONDS = 3600;

    /** Most seconds as a duration. */
    static final Duration MAX_TIMEOUT = Duration.ofSeconds(MAX_TIMEOUT_SECONDS);

    /** Most bytes of the file. */
    public static final int MAX_BYTES = 256 * 1024;

    /** How long the open and the read of the file may take. */
    private static final Duration OPEN_LIMIT = Duration.ofSeconds(5);

    private SuitesFile() {
    }

    /**
     * Reads and validates the file.
     *
     * @param file path of {@code suites.json}
     * @return the suites to run, in order
     * @throws InvalidSuitesException if the file is not a regular file, is too big or breaks the format
     * @throws IOException            if the file does not exist or cannot be read
     */
    public static SuitesSpec read(Path file) throws IOException {
        BasicFileAttributes attributes =
                Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isRegularFile()) {
            throw new InvalidSuitesException("suites.json must be a regular file, not a link or a directory: " + file);
        }
        if (attributes.size() > MAX_BYTES) {
            throw new InvalidSuitesException(
                    "suites.json has " + attributes.size() + " bytes and the most is " + MAX_BYTES);
        }
        byte[] content = readBounded(file, OPEN_LIMIT);
        if (content.length > MAX_BYTES) {
            throw new InvalidSuitesException("suites.json grew past " + MAX_BYTES + " bytes while it was read");
        }
        return SuitesJson.parse(content);
    }

    /**
     * Opens and reads the file on a separate daemon thread and gives up after {@code limit}. A file swapped for a FIFO
     * with no writer between the attribute check and the open would block the open forever; here the caller gets an
     * {@link IOException} instead and the stuck thread dies with the process.
     *
     * @param file  the file to read
     * @param limit how long to wait for the open and the read
     * @return at most {@code MAX_BYTES + 1} bytes of the file
     * @throws IOException if the file cannot be read in time
     */
    @SuppressWarnings("PMD.PreserveStackTrace") // the failure of the reading thread is rethrown as it is, with its own trace
    static byte[] readBounded(Path file, Duration limit) throws IOException {
        FutureTask<byte[]> task = new FutureTask<>(() -> readChannel(file));
        Thread reader = new Thread(task, "suites-json-reader");
        reader.setDaemon(true);
        reader.start();
        try {
            return task.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            throw new IOException("reading suites.json timed out after " + limit.toMillis() + " ms: " + file, e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException ioException) {
                throw ioException;
            }
            throw new IOException("failed to read suites.json", cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while reading suites.json", e);
        }
    }

    private static byte[] readChannel(Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            ByteBuffer buffer = ByteBuffer.allocate(MAX_BYTES + 1);
            int read = 0;
            while (buffer.hasRemaining() && read != -1) {
                read = channel.read(buffer);
            }
            buffer.flip();
            byte[] bytes = new byte[buffer.remaining()];
            buffer.get(bytes);
            return bytes;
        }
    }
}
