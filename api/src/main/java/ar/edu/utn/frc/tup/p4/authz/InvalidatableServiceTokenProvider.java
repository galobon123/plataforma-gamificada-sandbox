package ar.edu.utn.frc.tup.p4.authz;

/**
 * A {@link ServiceTokenProvider} that can discard everything it cached, for callers that learn the token was rejected
 * downstream. The starter's own provider has no such operation, so the host adds this seam.
 */
public interface InvalidatableServiceTokenProvider extends ServiceTokenProvider {

    /** Drops cached state so the next {@link #token} call obtains a fresh service token. */
    void invalidate();
}
