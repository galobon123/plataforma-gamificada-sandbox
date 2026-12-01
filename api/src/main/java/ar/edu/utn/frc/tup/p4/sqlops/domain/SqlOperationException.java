package ar.edu.utn.frc.tup.p4.sqlops.domain;

/** Safe operation error; material and SQL diagnostics must never be exception messages. */
public final class SqlOperationException extends RuntimeException {
    /** Serialization identity. */
    private static final long serialVersionUID = 1L;
    /** HTTP-independent operation failure. */
    private final Code category;

    /** Failure categories translated only at the HTTP adapter. */
    public enum Code {
        /** No configured or live capability. */
        UNAVAILABLE,
        /** Admission capacity exceeded. */
        CAPACITY,
        /** Identity reused with different material. */
        CONFLICT,
        /** Unknown or foreign operation. */
        NOT_FOUND,
        /** Request violates the versioned contract. */
        BAD_INPUT
    }

    /** Creates a safe failure.
     * @param failure failure code
     */
    public SqlOperationException(Code failure) {
        super("SQL operation " + failure.name().toLowerCase(java.util.Locale.ROOT));
        category = failure;
    }

    /** @return stable error category */
    public Code code() {
        return category;
    }
}
