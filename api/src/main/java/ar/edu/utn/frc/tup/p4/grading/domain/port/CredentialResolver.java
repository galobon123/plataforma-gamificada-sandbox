package ar.edu.utn.frc.tup.p4.grading.domain.port;

/**
 * Output port that resolves a credential reference in memory at dispatch time.
 */
public interface CredentialResolver {

    /**
     * Resolves the secret referenced by {@code credentialRef}.
     *
     * @param credentialRef reference string (e.g. {@code env:VAR})
     * @return the non-blank secret value in memory
     */
    String resolve(String credentialRef);

    /**
     * Checks whether {@code credentialRef} is valid and configured.
     *
     * @param credentialRef reference string to check
     * @return {@code true} if resolvable, {@code false} otherwise
     */
    boolean isConfigured(String credentialRef);
}
