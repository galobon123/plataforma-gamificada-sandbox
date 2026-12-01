package ar.edu.utn.frc.tup.p4.sql.engine;

/**
 * Runs SQL against a database that exists only for that run. Everything it
 * receives already passed the policy, and it never lets a failure of the
 * script escape as an exception: the outcome says what happened.
 */
public interface SqlEngine {

    /**
     * Runs a script in a fresh database.
     * @param request the setup, the script and the capture
     * @return the captured result or why there is none
     */
    SqlRunResult run(SqlRunRequest request);
}
