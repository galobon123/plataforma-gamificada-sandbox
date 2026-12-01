package ar.edu.utn.frc.tup.p4.sql.domain;

/**
 * Thrown when an SQL script breaks a rule of the policy before it runs. The
 * message is written for the student, so it is safe to show as it is; the
 * {@link SqlError} says the same in a form a front can translate.
 */
public class SqlPolicyViolationException extends RuntimeException {

    /**
     * Serial version identifier for the exception serialization.
     */
    private static final long serialVersionUID = 1L;

    /**
     * The error in structured form.
     */
    private final transient SqlError structuredError;

    /**
     * The token the violation is about, to find its position; null when there is none.
     */
    private final transient SqlToken offendingToken;

    /**
     * Creates the exception for a violation without a more specific code.
     * @param message what the script did that is not allowed
     */
    public SqlPolicyViolationException(String message) {
        this(message, SqlError.of(SqlErrorCode.UNKNOWN), null);
    }

    /**
     * Creates the exception keeping the failure that caused it.
     * @param message what the script did that is not allowed
     * @param cause the failure that revealed it
     */
    public SqlPolicyViolationException(String message, Throwable cause) {
        super(message, cause);
        this.structuredError = SqlError.of(SqlErrorCode.UNKNOWN);
        this.offendingToken = null;
    }

    /**
     * Creates the exception with its structured error.
     * @param message what the script did that is not allowed
     * @param structured the same, as code, parameters and position
     * @param at the token the violation is about, may be null
     */
    public SqlPolicyViolationException(String message, SqlError structured, SqlToken at) {
        super(message);
        this.structuredError = structured;
        this.offendingToken = at;
    }

    /**
     * The error in structured form.
     * @return the error
     */
    public SqlError error() {
        return structuredError;
    }

    /**
     * The token the violation is about.
     * @return the token, or null when the violation is not about one
     */
    public SqlToken offending() {
        return offendingToken;
    }

    /**
     * The same violation at a place of the script.
     * @param at the place
     * @return a copy that carries the position
     */
    public SqlPolicyViolationException withPosition(SqlPosition at) {
        return new SqlPolicyViolationException(getMessage(), structuredError.withPosition(at), offendingToken);
    }
}
