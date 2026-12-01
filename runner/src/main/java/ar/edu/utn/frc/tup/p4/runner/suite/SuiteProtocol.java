package ar.edu.utn.frc.tup.p4.runner.suite;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * Manages the hidden protocol directory of a suite run, which only holds the out of memory marker: the results travel
 * through a signed pipe (see {@link SuiteEvents}), not through a file.
 */
@SuppressWarnings("PMD.CommentSize")
final class SuiteProtocol {

    /** Suffix of the marker an honest out of memory leaves next to the given base path. */
    private static final String OOM_MARKER_SUFFIX = ".oom";

    private SuiteProtocol() {
    }

    /**
     * The marker that corroborates an out of memory exit (code 3) of the suite whose marker base path is given.
     *
     * <p>It lives in the hidden protocol directory, next to the given base path, so it is protected the same way:
     * anything else that ends the JVM with code 3 (a {@code System.exit(3)} of the student) does not create it, unless
     * it finds the directory, which is the known limit of the protocol (D7).
     *
     * @param markerBase base path of the suite inside the protocol directory (the marker is named after it)
     * @return where the marker is
     */
    static Path oomMarker(Path markerBase) {
        return markerBase.resolveSibling(markerBase.getFileName() + OOM_MARKER_SUFFIX);
    }

    /**
     * Whether the marker exists as a regular file; a link, a directory or nothing is not a marker.
     *
     * @param markerBase base path of the suite inside the protocol directory (the marker is named after it)
     * @return {@code true} if the suite left the out of memory marker
     */
    static boolean hasOomMarker(Path markerBase) {
        return Files.isRegularFile(oomMarker(markerBase), LinkOption.NOFOLLOW_LINKS);
    }

    /**
     * Creates a hidden, owner-only protocol directory inside workDir.
     *
     * @param workDir the working directory of the student
     * @return the created directory
     * @throws IOException if creation fails
     */
    static Path createDirectory(Path workDir) throws IOException {
        FileAttribute<?>[] attrs;
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            attrs = new FileAttribute<?>[] {
                PosixFilePermissions.asFileAttribute(
                        PosixFilePermissions.fromString("rwx------"))
            };
        } else {
            attrs = new FileAttribute<?>[0];
        }
        return Files.createTempDirectory(workDir, ".suite-protocol-", attrs);
    }

    /**
     * Removes a directory tree quietly.
     *
     * @param directory the directory to delete
     */
    static void deleteQuietly(Path directory) {
        try (Stream<Path> files = Files.walk(directory)) {
            files.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Best effort: an undeleted file does not change the result.
                }
            });
        } catch (IOException ignored) {
            // Best effort, as above.
        }
    }
}
