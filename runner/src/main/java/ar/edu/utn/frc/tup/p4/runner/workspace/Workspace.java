package ar.edu.utn.frc.tup.p4.runner.workspace;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * The working directory of a run: the student's project with the hidden tests laid over it.
 *
 * @param directory   directory the runner compiles and runs in
 * @param hiddenFiles relative paths of every file that came from the hidden tests, in archive order
 * @param skippedLinks symbolic links of the student's project that were not copied (never followed)
 */
@SuppressWarnings("PMD.CommentSize")
public record Workspace(Path directory, List<Path> hiddenFiles, int skippedLinks) {

    /**
     * Validates the workspace and keeps its own immutable copy of the file list.
     */
    public Workspace {
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(hiddenFiles, "hiddenFiles");
        hiddenFiles = List.copyOf(hiddenFiles);
        if (skippedLinks < 0) {
            throw new IllegalArgumentException("skippedLinks must not be negative");
        }
    }

    /**
     * Deletes the Java sources of the hidden tests. Call it after compiling and before running the student's
     * code. Calling it again is harmless. Note that compiled .class files remain in the work directory as a known
     * accepted limit (see odd/tasks/hu-4-3-runner-main.md D9).
     *
     * @return the relative paths of the sources that were deleted
     * @throws IOException if a source cannot be deleted
     */
    public List<Path> removeHiddenTestSources() throws IOException {
        return HiddenTestSources.remove(directory, hiddenFiles);
    }
}
