package ar.edu.utn.frc.tup.p4.agent.run;

/** The runner could not be prepared or run; the message is a reason, never a value. */
public class RunException extends Exception {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message short reason without entry names or other input
     */
    public RunException(String message) {
        super(message);
    }

    /**
     * Creates the exception keeping the underlying failure as the cause.
     *
     * @param message short reason without entry names or other input
     * @param cause   the I/O or daemon failure
     */
    public RunException(String message, Throwable cause) {
        super(message, cause);
    }
}
