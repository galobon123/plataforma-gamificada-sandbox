package ar.edu.utn.frc.tup.p4.agent.normalize;

/** The JUnit XML of a suite is missing, malformed or does not match the suites of the manifest. */
public class InvalidJUnitReportException extends Exception {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the failure.
     *
     * @param message what went wrong, without report content
     */
    public InvalidJUnitReportException(String message) {
        super(message);
    }
}
