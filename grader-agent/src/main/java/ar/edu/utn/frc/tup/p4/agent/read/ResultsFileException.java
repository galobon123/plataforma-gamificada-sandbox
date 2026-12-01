package ar.edu.utn.frc.tup.p4.agent.read;

import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;

/** results.json was refused before parsing; the message is fixed text. */
public final class ResultsFileException extends Exception {

    private static final long serialVersionUID = 1L;

    /** Which cause the agent publishes. */
    private final CauseCode causeCode;

    /**
     * Creates the exception.
     *
     * @param cause     the cause to publish
     * @param message   fixed text, never content of the file
     */
    public ResultsFileException(CauseCode cause, String message) {
        super(message);
        this.causeCode = cause;
    }

    /**
     * Creates the exception keeping an I/O failure as the cause.
     *
     * @param cause     the cause to publish
     * @param message   fixed text, never content of the file
     * @param ioFailure the I/O failure
     */
    public ResultsFileException(CauseCode cause, String message, Throwable ioFailure) {
        super(message, ioFailure);
        this.causeCode = cause;
    }

    /**
     * The cause to publish.
     *
     * @return the code
     */
    public CauseCode code() {
        return causeCode;
    }
}
