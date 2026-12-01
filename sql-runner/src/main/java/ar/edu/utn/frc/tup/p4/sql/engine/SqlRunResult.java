package ar.edu.utn.frc.tup.p4.sql.engine;

import ar.edu.utn.frc.tup.p4.sql.domain.SqlTable;

/**
 * Outcome of one execution: the captured table or the failure, never both.
 * @param table the captured result, null on failure
 * @param failure why there is no result, null on success
 * @param durationMs milliseconds the execution took
 */
public record SqlRunResult(SqlTable table, SqlFailure failure, long durationMs) {

    /**
     * Builds a successful outcome.
     * @param table the captured result
     * @param durationMs the duration
     * @return the outcome
     */
    public static SqlRunResult success(SqlTable table, long durationMs) {
        return new SqlRunResult(table, null, durationMs);
    }

    /**
     * Builds a failed outcome.
     * @param kind the kind of failure
     * @param message the message for the student
     * @param durationMs the duration
     * @return the outcome
     */
    public static SqlRunResult failure(SqlFailure.Kind kind, String message, long durationMs) {
        return new SqlRunResult(null, new SqlFailure(kind, message), durationMs);
    }

    /**
     * Builds a failed outcome from a failure that is already described.
     * @param failure the failure
     * @param durationMs the duration
     * @return the outcome
     */
    public static SqlRunResult failure(SqlFailure failure, long durationMs) {
        return new SqlRunResult(null, failure, durationMs);
    }

    /**
     * Tells whether the execution produced a result.
     * @return true on success
     */
    public boolean isSuccess() {
        return failure == null;
    }
}
