package ar.edu.utn.frc.tup.p4.agent.read;

import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import ar.edu.utn.frc.tup.p4.runner.result.ResultsJsonWriter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;

/** Reads results.json without following links or blocking on a FIFO (D3). */
public final class ResultsFile {

    /** Largest array the JVM can allocate safely. */
    private static final long MAX_ARRAY = Integer.MAX_VALUE - 8;

    private ResultsFile() {
    }

    /**
     * Reads the file; call only after the container ended (no writer left).
     *
     * @param outputDir directory the agent mounted as the runner output
     * @param maxBytes  most bytes accepted
     * @return the content
     * @throws ResultsFileException if missing, irregular, huge, unreadable
     */
    public static byte[] read(Path outputDir, long maxBytes) throws ResultsFileException {
        return read(outputDir, ResultsJsonWriter.FILE_NAME, maxBytes);
    }

    /**
     * Reads another file of the output directory with the same rules; call only after the container ended.
     *
     * @param outputDir directory the agent mounted as the container output
     * @param fileName  name of the file, a plain name chosen by the agent, never by the student
     * @param maxBytes  most bytes accepted
     * @return the content
     * @throws ResultsFileException if missing, irregular, huge, unreadable
     */
    public static byte[] read(Path outputDir, String fileName, long maxBytes) throws ResultsFileException {
        Path file = outputDir.resolve(fileName);
        BasicFileAttributes attributes = attributesOf(file, fileName);
        // Checked before opening: opening a FIFO for reading blocks forever.
        if (!attributes.isRegularFile()) {
            throw new ResultsFileException(CauseCode.RESULTS_NOT_REGULAR_FILE, fileName + " is not a regular file");
        }
        long limit = effectiveLimit(maxBytes);
        if (attributes.size() > limit) {
            throw tooLarge(fileName, limit);
        }
        try (InputStream in = Files.newInputStream(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            // One byte over the cap tells that the file grew after the check.
            byte[] content = in.readNBytes((int) limit + 1);
            if (content.length > limit) {
                throw tooLarge(fileName, limit);
            }
            return content;
        } catch (IOException e) {
            throw new ResultsFileException(CauseCode.RESULTS_UNREADABLE, fileName + " could not be read", e);
        }
    }

    // A file is read whole or refused, never cut: the limit leaves room for
    // the one extra byte that tells the file grew.
    static long effectiveLimit(long maxBytes) {
        return Math.min(maxBytes, MAX_ARRAY - 1);
    }

    private static BasicFileAttributes attributesOf(Path file, String fileName) throws ResultsFileException {
        try {
            return Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException e) {
            throw new ResultsFileException(CauseCode.RESULTS_MISSING, fileName + " does not exist", e);
        } catch (IOException e) {
            throw new ResultsFileException(CauseCode.RESULTS_UNREADABLE, fileName + " could not be inspected", e);
        }
    }

    private static ResultsFileException tooLarge(String fileName, long maxBytes) {
        return new ResultsFileException(CauseCode.RESULTS_TOO_LARGE, fileName + " is over " + maxBytes + " bytes");
    }
}
