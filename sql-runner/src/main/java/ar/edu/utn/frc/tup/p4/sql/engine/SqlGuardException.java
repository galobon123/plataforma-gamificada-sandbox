package ar.edu.utn.frc.tup.p4.sql.engine;

/**
 * Thrown when the execution guard stops or refuses an execution. The message
 * is written for the student.
 */
public class SqlGuardException extends RuntimeException {

    /**
     * Serial version identifier for the exception serialization.
     */
    private static final long serialVersionUID = 1L;

    /**
     * Why the guard stopped or refused the execution.
     */
    public enum Reason {
        /** The execution ran longer than allowed. */
        TIMEOUT("The script took too long and was stopped"),
        /** The execution allocated more memory than allowed. */
        MEMORY("The script used too much memory and was stopped"),
        /** There was no free slot to run the execution. */
        BUSY("The service is busy running other scripts, try again in a moment");

        /**
         * Message for the student.
         */
        private final String text;

        Reason(String message) {
            this.text = message;
        }

        /**
         * The message for the student.
         * @return the message
         */
        public String message() {
            return text;
        }
    }

    /**
     * The reason.
     */
    private final Reason why;

    /**
     * Creates the exception.
     * @param reason the reason the execution was stopped or refused
     */
    public SqlGuardException(Reason reason) {
        super(reason.message());
        this.why = reason;
    }

    /**
     * Why the execution was stopped or refused.
     * @return the reason
     */
    public Reason reason() {
        return why;
    }
}
