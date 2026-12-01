package ar.edu.utn.frc.tup.p4.agent.normalize;

/** The {@code junit.xml} of a Vitest run cannot be read: an infrastructure failure, never a grade. */
public final class InvalidVitestReportException extends Exception {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what is wrong; it never quotes the report
     */
    public InvalidVitestReportException(String message) {
        super(message);
    }
}
