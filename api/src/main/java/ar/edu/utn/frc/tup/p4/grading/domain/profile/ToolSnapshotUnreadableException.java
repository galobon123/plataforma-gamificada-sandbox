package ar.edu.utn.frc.tup.p4.grading.domain.profile;

/**
 * The tool snapshot stored on a grading job cannot be read: malformed JSON, or a required key missing
 * or null (HU-12.3-T2). The job cannot run with a guessed limit, so the caller fails that job only.
 */
public final class ToolSnapshotUnreadableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message what is wrong with the stored snapshot
     */
    public ToolSnapshotUnreadableException(final String message) {
        super(message);
    }

    /**
     * @param message what is wrong with the stored snapshot
     * @param cause the parse failure
     */
    public ToolSnapshotUnreadableException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
