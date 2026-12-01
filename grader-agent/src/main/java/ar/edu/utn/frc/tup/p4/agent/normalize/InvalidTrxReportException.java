package ar.edu.utn.frc.tup.p4.agent.normalize;

/** A malformed or incomplete TRX is infrastructure failure, never an academic result. */
public final class InvalidTrxReportException extends Exception {
    private static final long serialVersionUID = 1L;

    /** Creates a sanitized failure.
     * @param message explanation without report contents
     */
    public InvalidTrxReportException(String message) {
        super(message);
    }
}
