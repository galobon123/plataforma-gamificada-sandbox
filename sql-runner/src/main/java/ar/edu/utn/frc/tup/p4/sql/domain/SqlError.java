package ar.edu.utn.frc.tup.p4.sql.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Why a script failed, in a form a front can turn into its own message. The technical message
 * travels beside it, not in it.
 * @param code what kind of error it was
 * @param params the values the code explains itself with, see {@link SqlErrorCode}
 * @param position where in the script the error is, null when it can not be told with certainty
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.UnusedAssignment"})
public record SqlError(SqlErrorCode code, Map<String, Object> params, SqlPosition position) {

    /**
     * Creates the error with its own copy of the parameters.
     * @param code what kind of error it was
     * @param params the parameters, may be null
     * @param position where the error is, may be null
     */
    public SqlError {
        params = params == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(params));
    }

    /**
     * An error without parameters or position.
     * @param code the code
     * @return the error
     */
    public static SqlError of(SqlErrorCode code) {
        return new SqlError(code, Map.of(), null);
    }

    /**
     * The same error at a place.
     * @param at the place, may be null
     * @return the error with the position
     */
    public SqlError withPosition(SqlPosition at) {
        return new SqlError(code, params, at);
    }
}
