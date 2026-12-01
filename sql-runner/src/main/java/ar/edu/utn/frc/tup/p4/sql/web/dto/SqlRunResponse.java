package ar.edu.utn.frc.tup.p4.sql.web.dto;

import ar.edu.utn.frc.tup.p4.sql.domain.SqlError;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlErrorCode;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlPosition;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

/**
 * What a trial run returned. A script that fails is not an HTTP error: the
 * status is {@code ERROR} and {@code error} says why.
 * @param status {@code OK} when the script produced a result, {@code ERROR} otherwise
 * @param columns the column labels, only with status OK
 * @param rows the rows, at most the run limit, only with status OK
 * @param rowCount the rows returned, only with status OK
 * @param truncated whether the result had more rows or cells than are returned, only with status OK
 * @param durationMs milliseconds the run took
 * @param error why the script produced no result, only with status ERROR
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@SuppressWarnings({"PMD.UnusedAssignment", "PMD.CommentSize"})
public record SqlRunResponse(
        @JsonProperty("status") String status,
        @JsonProperty("columns") List<String> columns,
        @JsonProperty("rows") List<List<Object>> rows,
        @JsonProperty("row_count") Integer rowCount,
        @JsonProperty("truncated") Boolean truncated,
        @JsonProperty("duration_ms") long durationMs,
        @JsonProperty("error") RunError error) {

    /**
     * Status of a run that produced a result.
     */
    public static final String OK = "OK";

    /**
     * Status of a run that did not.
     */
    public static final String ERROR = "ERROR";

    /**
     * Why a run produced no result.
     * @param kind {@code REJECTED}, {@code SCRIPT_ERROR}, {@code TIMEOUT} or {@code MEMORY}
     * @param code the stable code of the error, see {@link SqlErrorCode}
     * @param message the technical explanation, in English, safe to show
     * @param params the values the code explains itself with; empty when it has none
     * @param position where in the script the error is, only when it can be told with certainty
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RunError(
            @JsonProperty("kind") String kind,
            @JsonProperty("code") SqlErrorCode code,
            @JsonProperty("message") String message,
            @JsonProperty("params") Map<String, Object> params,
            @JsonProperty("position") SqlPosition position) {

        /**
         * Describes a failure.
         * @param kind the kind of failure
         * @param message the technical message
         * @param error the failure as code, parameters and position
         * @return the error of the response
         */
        public static RunError of(String kind, String message, SqlError error) {
            return new RunError(kind, error.code(), message, error.params(), error.position());
        }
    }
}
