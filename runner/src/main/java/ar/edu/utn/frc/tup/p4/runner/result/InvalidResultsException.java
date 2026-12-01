package ar.edu.utn.frc.tup.p4.runner.result;

/**
 * A results.json was refused: malformed, another schema, wrong shape or
 * contradictory. The message is fixed text and never repeats the file.
 */
public final class InvalidResultsException extends Exception {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message why the file was refused
     */
    public InvalidResultsException(String message) {
        super(message);
    }

    /**
     * Creates the exception keeping the failure that caused it.
     *
     * @param message why the file was refused
     * @param cause   the failure behind it, without its message
     */
    public InvalidResultsException(String message, Throwable cause) {
        super(message, cause);
    }
}
