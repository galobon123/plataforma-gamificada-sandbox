package ar.edu.utn.frc.tup.p4.agent;

/** The flow failed; the message has no token and says if an INFRA_ERROR was sent. */
public final class GradingFlowException extends Exception {

    private static final long serialVersionUID = 1L;

    /** Where the flow stopped. */
    public enum Stage {
        /** No manifest was obtained, so the job was not claimed. */
        MANIFEST,
        /** The job was claimed and a later step failed; an INFRA_ERROR is published for it. */
        AFTER_MANIFEST
    }

    /** Where the flow stopped. */
    private final Stage failedAt;

    /**
     * Creates the exception.
     *
     * @param stage   where the flow stopped
     * @param message what failed, with no token or body text
     * @param cause   the failure of the step
     */
    public GradingFlowException(Stage stage, String message, Exception cause) {
        super(message, cause);
        this.failedAt = stage;
    }

    /**
     * Tells where the flow stopped.
     *
     * @return the stage
     */
    public Stage stage() {
        return failedAt;
    }
}
