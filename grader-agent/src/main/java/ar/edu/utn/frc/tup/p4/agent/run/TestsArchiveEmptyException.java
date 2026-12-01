package ar.edu.utn.frc.tup.p4.agent.run;

/**
 * Thrown when the tests repository archive does not contain any test files
 * under the configured tests path.
 */
public class TestsArchiveEmptyException extends RunException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message short reason without entry names or other input
     */
    public TestsArchiveEmptyException(String message) {
        super(message);
    }

    /**
     * Creates the exception keeping the underlying failure as the cause.
     *
     * @param message short reason without entry names or other input
     * @param cause   the underlying failure
     */
    public TestsArchiveEmptyException(String message, Throwable cause) {
        super(message, cause);
    }
}
