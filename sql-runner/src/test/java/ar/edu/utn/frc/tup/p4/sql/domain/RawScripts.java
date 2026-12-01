package ar.edu.utn.frc.tup.p4.sql.domain;

import java.util.List;

/**
 * Builds scripts that skip the policy, so tests can check that the engine
 * stays safe even if a statement gets past it.
 */
public final class RawScripts {

    private RawScripts() {
    }

    /**
     * Wraps statements without checking them.
     * @param statements the statements, one by one
     * @return the script
     */
    public static SqlScript of(String... statements) {
        return new SqlScript(List.of(statements), String.join(";", statements));
    }

    /**
     * Checks a setup script with the setup limits, as the grader does.
     * @param script the script
     * @return the checked script
     */
    public static SqlScript setup(String script) {
        return SqlPolicy.checkSetup(script, SqlLimits.setup());
    }

    /**
     * Checks a student script with the student limits.
     * @param script the script
     * @param kind the kind of the exercise
     * @return the checked script
     */
    public static SqlScript student(String script, SqlKind kind) {
        return SqlPolicy.checkStudent(script, kind, SqlLimits.student());
    }
}
