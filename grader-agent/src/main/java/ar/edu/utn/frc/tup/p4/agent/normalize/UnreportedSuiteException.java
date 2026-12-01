package ar.edu.utn.frc.tup.p4.agent.normalize;

/**
 * A suite selects classes or methods that the report does not carry, typically because the hidden test class was never
 * put where the runner compiles it. The message is made of manifest text only (suite id, class and method names), so
 * the caller may show it as the cause detail; every other {@link InvalidJUnitReportException} keeps a generic detail.
 */
public final class UnreportedSuiteException extends InvalidJUnitReportException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the failure.
     *
     * @param message which suite selected what the run did not report, from the manifest only
     */
    public UnreportedSuiteException(String message) {
        super(message);
    }
}
