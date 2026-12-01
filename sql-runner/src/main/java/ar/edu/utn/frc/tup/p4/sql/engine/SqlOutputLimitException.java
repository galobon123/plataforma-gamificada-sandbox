package ar.edu.utn.frc.tup.p4.sql.engine;

/** No partial oversized catalog can be mistaken for complete evidence. */
public final class SqlOutputLimitException extends RuntimeException {
    /** Serialization identity. */
    private static final long serialVersionUID = 1L;

    /** Creates a safe limit failure without SQL or row data. */
    public SqlOutputLimitException() {
        super("SQL output exceeds the configured limit");
    }
}
