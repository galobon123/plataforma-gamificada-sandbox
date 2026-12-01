package ar.edu.utn.frc.tup.p4.sql.engine;

/** Teacher setup failures cannot become student script failures or grades. */
public final class SqlSetupException extends RuntimeException {
    /** Serialization identity. */
    private static final long serialVersionUID = 1L;

    /** Creates a private setup failure.
     * @param failure private JDBC diagnostic, never serialized
     */
    public SqlSetupException(java.sql.SQLException failure) {
        super("The exercise setup failed", failure);
    }
}
