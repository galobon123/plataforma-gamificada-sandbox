package ar.edu.utn.frc.tup.p4.grading.usecase;

/** The wanted entry could not be read from a tarball. */
public class TarballEntryException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message what went wrong
     */
    public TarballEntryException(final String message) {
        super(message);
    }

    /**
     * @param message what went wrong
     * @param cause the underlying failure
     */
    public TarballEntryException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
