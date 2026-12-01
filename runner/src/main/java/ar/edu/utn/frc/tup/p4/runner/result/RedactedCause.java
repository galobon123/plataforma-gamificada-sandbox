package ar.edu.utn.frc.tup.p4.runner.result;

import tools.jackson.core.JacksonException;
import tools.jackson.core.TokenStreamLocation;

/** A failure kept for its type, place and stack trace, never its message. */
final class RedactedCause extends Exception {

    private static final long serialVersionUID = 1L;

    private RedactedCause(String message) {
        super(message);
    }

    /**
     * Copies a failure without its message, which may quote results.json.
     *
     * @param failure what Jackson or a record constructor threw
     * @return a cause with the same type name, place and stack trace
     */
    static RedactedCause of(Exception failure) {
        StringBuilder message = new StringBuilder(failure.getClass().getName());
        if (failure instanceof JacksonException jackson && jackson.getLocation() != null) {
            TokenStreamLocation location = jackson.getLocation();
            message.append(" at line ").append(location.getLineNr())
                    .append(", column ").append(location.getColumnNr());
        }
        RedactedCause cause = new RedactedCause(message.toString());
        cause.setStackTrace(failure.getStackTrace());
        return cause;
    }
}
