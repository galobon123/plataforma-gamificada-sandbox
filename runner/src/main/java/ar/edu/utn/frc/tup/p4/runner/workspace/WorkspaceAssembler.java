package ar.edu.utn.frc.tup.p4.runner.workspace;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;

/**
 * Builds the working directory of a run: copies the student's project and extracts the hidden tests over it.
 *
 * <p>The order is the rule: the hidden tests are extracted last, so a file the student created at the same path as a
 * hidden test is replaced by the hidden one. Without that, the student could swap a test for one that always passes.
 * If the assembly fails half way, the working directory is left as it is and the caller must discard it.
 */
@SuppressWarnings("PMD.CommentSize")
public final class WorkspaceAssembler {

    /** Extracts the hidden tests over the copy. */
    private final TarExtractor extractor;

    /** Bounds the copy of the student's project. */
    private final CopyLimits copyLimits;

    /**
     * Creates an assembler.
     *
     * @param hiddenTestsExtractor reads the tar of the hidden tests under the limits of the run
     */
    public WorkspaceAssembler(TarExtractor hiddenTestsExtractor) {
        this(hiddenTestsExtractor, CopyLimits.defaults());
    }

    /**
     * Creates an assembler with its own limits for the copy of the student's project.
     *
     * @param hiddenTestsExtractor reads the tar of the hidden tests under the limits of the run
     * @param projectLimits        most files and bytes the student's project may have
     */
    public WorkspaceAssembler(TarExtractor hiddenTestsExtractor, CopyLimits projectLimits) {
        this.extractor = hiddenTestsExtractor;
        this.copyLimits = projectLimits;
    }

    /**
     * Builds the working directory.
     *
     * @param studentDir  the student's project, read-only
     * @param hiddenTests tar with the hidden tests
     * @param workDir     directory to build in: missing or empty
     * @return the workspace, ready to compile
     * @throws UnsafeArchiveException if the tar breaks the extraction policy
     * @throws IOException            if a file cannot be read or written
     */
    public Workspace assemble(Path studentDir, InputStream hiddenTests, Path workDir) throws IOException {
        StudentProjectCopier.Result copied = StudentProjectCopier.copy(studentDir, workDir, copyLimits);
        List<Path> hiddenFiles = extractor.extract(hiddenTests, workDir);
        return new Workspace(workDir.toRealPath(), hiddenFiles, copied.linksSkipped());
    }
}
