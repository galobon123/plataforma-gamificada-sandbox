package ar.edu.utn.frc.tup.p4.runner.workspace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Deletes the sources of the hidden tests once they are compiled, before the student's code runs.
 *
 * <p>The student's code runs in the same container as the tests, so it could read their sources and learn what they
 * assert. Only {@code .java} files are removed, whatever the capitalization of the extension: the resources a test
 * needs at run time (data files) stay. The compiled classes remain on disk; that residual risk is accepted in the
 * first version.
 */
@SuppressWarnings("PMD.CommentSize")
public final class HiddenTestSources {

    /** Extension of a Java source, compared ignoring case. */
    private static final String JAVA_EXTENSION = ".java";

    private HiddenTestSources() {
    }

    /**
     * Deletes the Java sources among the hidden files. A file that is already gone is not an error.
     *
     * @param workDir     working directory the files were extracted into
     * @param hiddenFiles paths, relative to the working directory, of the files that came from the hidden tests
     * @return the relative paths of the sources that were deleted
     * @throws IllegalArgumentException if a path leaves the working directory
     * @throws IOException              if a source cannot be deleted
     */
    public static List<Path> remove(Path workDir, List<Path> hiddenFiles) throws IOException {
        Path root = workDir.toAbsolutePath().normalize();
        List<Path> removed = new ArrayList<>();
        for (Path relative : hiddenFiles) {
            Path file = root.resolve(relative).normalize();
            if (!file.startsWith(root) || file.equals(root)) {
                throw new IllegalArgumentException("'" + relative + "' leaves the working directory");
            }
            if (isJavaSource(relative) && !Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)
                    && Files.deleteIfExists(file)) {
                removed.add(relative);
            }
        }
        return List.copyOf(removed);
    }

    private static boolean isJavaSource(Path relative) {
        return relative.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(JAVA_EXTENSION);
    }
}
