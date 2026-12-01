package ar.edu.utn.frc.tup.p4.runner.workspace;

/**
 * Upper bounds for an archive the runner did not build. A hostile or broken archive must run into a limit and
 * be rejected, never fill the disk of the container.
 *
 * <p>{@link #supervisorDefaults()} are the numbers the current supervisor enforces on a bundle
 * ({@code images/common/supervisor.sh}), so both ways in refuse the same archives.
 *
 * @param maxEntries    most entries (files and directories) the archive may contain
 * @param maxFileBytes  most bytes one file may declare
 * @param maxTotalBytes most bytes all the files together may declare
 * @param maxPathLength most bytes (UTF-8) the name of an entry may have, without the trailing slash
 * @param maxDepth      most levels (path elements, the file name included) an entry may have
 */
@SuppressWarnings("PMD.CommentSize")
public record TarLimits(int maxEntries, long maxFileBytes, long maxTotalBytes, int maxPathLength,
                        int maxDepth) {

    /** Entries the supervisor accepts in one tar. */
    private static final int SUPERVISOR_MAX_ENTRIES = 500;
    /** Bytes per file chosen here: the supervisor sets no limit per file. */
    private static final long SUPERVISOR_MAX_FILE_BYTES = 1024L * 1024;
    /** Bytes in a whole bundle: the supervisor limit. */
    private static final long SUPERVISOR_MAX_TOTAL_BYTES = 2L * 1024 * 1024;
    /** Bytes in the name of an entry. */
    private static final int SUPERVISOR_MAX_PATH_LENGTH = 256;
    /** Levels of a path. */
    private static final int SUPERVISOR_MAX_DEPTH = 10;

    /**
     * Validates that every limit leaves room for at least one entry.
     */
    public TarLimits {
        if (maxEntries < 1 || maxFileBytes < 1 || maxTotalBytes < 1 || maxPathLength < 1 || maxDepth < 1) {
            throw new IllegalArgumentException("every tar limit must be at least 1");
        }
        if (maxFileBytes > maxTotalBytes) {
            throw new IllegalArgumentException("the limit per file cannot exceed the limit for the whole archive");
        }
    }

    /**
     * The limits of the current supervisor: 500 entries, names of 256 bytes, 10 levels and 2 MiB in total
     * (its bundle limit). The supervisor sets no limit per file; 1 MiB is chosen here.
     *
     * @return the default limits
     */
    public static TarLimits supervisorDefaults() {
        return new TarLimits(SUPERVISOR_MAX_ENTRIES, SUPERVISOR_MAX_FILE_BYTES, SUPERVISOR_MAX_TOTAL_BYTES,
                SUPERVISOR_MAX_PATH_LENGTH, SUPERVISOR_MAX_DEPTH);
    }
}
