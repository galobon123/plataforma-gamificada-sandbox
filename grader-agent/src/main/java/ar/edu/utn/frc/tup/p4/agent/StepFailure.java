package ar.edu.utn.frc.tup.p4.agent;

import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;

/** A step after the manifest failed: which reason it is, and the original failure. */
final class StepFailure extends Exception {

    private static final long serialVersionUID = 1L;

    /** The reason the step maps to. */
    private final CauseCode causeCode;
    /** The failure as it was thrown. */
    private final Exception thrown;

    /**
     * Creates the failure.
     *
     * @param code    the reason of the step
     * @param detail  our own text for the cause: no token, body or entry name
     * @param failure the failure as it was thrown
     */
    StepFailure(CauseCode code, String detail, Exception failure) {
        super(detail, failure);
        this.causeCode = code;
        this.thrown = failure;
    }

    /**
     * Tells the reason of the step.
     *
     * @return the code
     */
    CauseCode code() {
        return causeCode;
    }

    /**
     * Gives the failure as it was thrown.
     *
     * @return the original exception
     */
    Exception original() {
        return thrown;
    }
}
