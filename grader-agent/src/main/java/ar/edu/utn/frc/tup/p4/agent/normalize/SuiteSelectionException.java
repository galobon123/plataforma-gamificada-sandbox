package ar.edu.utn.frc.tup.p4.agent.normalize;

/**
 * A suite selects tests that the run did not report, typically because the hidden test class was never put where the
 * runner compiles it. The message is made of manifest text only (suite id and class names), so it is safe to show.
 */
final class SuiteSelectionException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the failure.
     *
     * @param message which suite selected what, from the manifest only
     */
    SuiteSelectionException(String message) {
        super(message);
    }
}
