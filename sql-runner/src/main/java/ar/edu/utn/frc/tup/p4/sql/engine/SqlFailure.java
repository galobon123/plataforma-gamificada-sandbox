package ar.edu.utn.frc.tup.p4.sql.engine;

import ar.edu.utn.frc.tup.p4.sql.domain.SqlError;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlErrorCode;

/**
 * Why a script did not produce a result. The message never carries stack
 * traces, paths or internal names.
 * @param kind what kind of failure it was
 * @param message the message for the student
 * @param error the same failure as a code with parameters and, when known, a position
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.UnusedAssignment"})
public record SqlFailure(Kind kind, String message, SqlError error) {

    /**
     * Kinds of failure.
     */
    public enum Kind {
        /** The script was rejected by the policy before it ran. */
        REJECTED,
        /** The engine reported an error running the script. */
        SCRIPT_ERROR,
        /** The script ran longer than allowed. */
        TIMEOUT,
        /** The script used more memory than allowed. */
        MEMORY,
        /** There was no free slot to run the script. */
        BUSY
    }

    /**
     * Creates the failure, completing the error when it is missing.
     * @param kind what kind of failure it was
     * @param message the message for the student
     * @param error the structured error, may be null
     */
    public SqlFailure {
        error = error == null ? SqlError.of(codeOf(kind)) : error;
    }

    /**
     * Creates a failure whose code follows from its kind.
     * @param failureKind what kind of failure it was
     * @param text the message for the student
     */
    public SqlFailure(Kind failureKind, String text) {
        this(failureKind, text, null);
    }

    private static SqlErrorCode codeOf(Kind kind) {
        return switch (kind) {
            case TIMEOUT -> SqlErrorCode.TIMEOUT;
            case MEMORY -> SqlErrorCode.MEMORY;
            case REJECTED, SCRIPT_ERROR, BUSY -> SqlErrorCode.UNKNOWN;
        };
    }
}
