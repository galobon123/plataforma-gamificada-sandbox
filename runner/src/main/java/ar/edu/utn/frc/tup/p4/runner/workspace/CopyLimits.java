package ar.edu.utn.frc.tup.p4.runner.workspace;

/**
 * Upper bounds for the copy of the student's project. The project is mounted read-only and bounded by the agent, but
 * the copy goes to a working directory of limited size, so a project over the limits fails with a clear message
 * instead of filling it.
 *
 * <p>{@link #defaults()} are chosen here (the supervisor has no equivalent): 10,000 files and 16 MiB, leaving 48 MiB in
 * a 64 MiB working directory tmpfs for hidden tests and compiled classes. The copy also allows at most 1,000 child
 * directories and 20 directory levels below the source root. The caller can pass its own limits.
 *
 * @param maxFiles most regular files the project may have
 * @param maxBytes most bytes all the regular files together may have
 * @param maxDirectories most directories below the source root; the root itself is excluded
 * @param maxDepth most directory levels below the source root, which has depth zero
 */
@SuppressWarnings("PMD.CommentSize")
public record CopyLimits(int maxFiles, long maxBytes, int maxDirectories, int maxDepth) {

    /** Files in a default copy. */
    private static final int DEFAULT_MAX_FILES = 10_000;

    /** Bytes in a default copy: 16 MiB. */
    private static final long DEFAULT_MAX_BYTES = 16L * 1024 * 1024;

    /** Child directories in a default copy; the source root is excluded. */
    private static final int DEFAULT_MAX_DIRECTORIES = 1_000;

    /** Directory levels below the source root in a default copy. */
    private static final int DEFAULT_MAX_DEPTH = 20;

    /**
     * Retains the file/byte constructor with default directory limits.
     *
     * @param fileLimit most regular files the project may have
     * @param byteLimit most bytes all the regular files together may have
     */
    public CopyLimits(int fileLimit, long byteLimit) {
        this(fileLimit, byteLimit, DEFAULT_MAX_DIRECTORIES, DEFAULT_MAX_DEPTH);
    }

    /**
     * Validates that every limit is positive.
     */
    public CopyLimits {
        if (maxFiles < 1 || maxBytes < 1 || maxDirectories < 1 || maxDepth < 1) {
            throw new IllegalArgumentException("every copy limit must be at least 1");
        }
    }

    /**
     * The default limits.
     *
     * @return 10,000 files, 16 MiB, 1,000 child directories and 20 directory levels
     */
    public static CopyLimits defaults() {
        return new CopyLimits(DEFAULT_MAX_FILES, DEFAULT_MAX_BYTES);
    }
}
