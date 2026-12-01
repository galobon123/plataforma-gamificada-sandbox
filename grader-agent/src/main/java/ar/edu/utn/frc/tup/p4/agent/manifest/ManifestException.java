package ar.edu.utn.frc.tup.p4.agent.manifest;

/**
 * The manifest was refused; the message names the key, and any value it
 * quotes is escaped and cut.
 */
public final class ManifestException extends Exception {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message names the offending key; values are escaped and cut
     */
    public ManifestException(String message) {
        super(message);
    }

    /**
     * Creates the exception keeping the underlying failure as the cause.
     *
     * @param message names the offending key; values are escaped and cut
     * @param cause   the failure behind it
     */
    public ManifestException(String message, Throwable cause) {
        super(message, cause);
    }
}
