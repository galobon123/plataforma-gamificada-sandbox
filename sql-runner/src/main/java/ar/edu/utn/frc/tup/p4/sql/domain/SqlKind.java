package ar.edu.utn.frc.tup.p4.sql.domain;

/**
 * Family of an SQL exercise. It decides which statements the student may
 * write and how the answer is compared with the reference.
 */
public enum SqlKind {

    /**
     * The student writes a query; the rows it returns are compared.
     */
    QUERY,

    /**
     * The student modifies data; the state left by the script is compared.
     */
    DML,

    /**
     * The student defines structures; the state left by the script is compared.
     */
    DDL;

    /**
     * Tells whether the exercise is compared through a verification query
     * that reads the final state, instead of through the script result.
     * @return true for data and definition exercises
     */
    public boolean needsVerifyQuery() {
        return this != QUERY;
    }
}
