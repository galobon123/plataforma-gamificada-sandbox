package ar.edu.utn.frc.tup.p4.grading.domain.manifest;

/**
 * The job exists but no valid manifest can be built for it (config absent or unreadable, profile not
 * configured, a contract rule broken). It is not the agent's fault: HU-3.1-T2 maps it to an internal error.
 */
public class ManifestUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message why the manifest cannot be built, naming the job
     */
    public ManifestUnavailableException(final String message) {
        super(message);
    }

    /**
     * @param message why the manifest cannot be built, naming the job
     * @param cause the underlying failure
     */
    public ManifestUnavailableException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
