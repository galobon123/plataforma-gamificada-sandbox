package ar.edu.utn.frc.tup.p4.sql.engine;

import ar.edu.utn.frc.tup.p4.sql.domain.SqlScript;

import java.util.List;

/**
 * One execution: a fresh database where the setup scripts run with full
 * rights, then the script of the student (or of the reference) runs with a
 * user that has none, then the result is captured.
 * @param setup the schema and the seed, applied in order
 * @param script the script under test
 * @param capture the query that reads the final state, or null to capture the result of the last
 *        statement of the script
 * @param maxRows rows to read from the captured result before marking it truncated
 */
@SuppressWarnings({"PMD.UnusedAssignment", "PMD.CommentSize"})
public record SqlRunRequest(List<SqlScript> setup, SqlScript script, SqlScript capture, int maxRows) {

    /**
     * Creates the request with an immutable copy of the setup.
     * @param setup the setup scripts
     * @param script the script under test
     * @param capture the capture query, null for the last statement of the script
     * @param maxRows rows to read from the captured result
     */
    public SqlRunRequest {
        setup = List.copyOf(setup);
    }
}
