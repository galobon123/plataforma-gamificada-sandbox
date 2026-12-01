package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import java.security.PublicKey;

/**
 * Provider that resolves a {@link PublicKey} given its key identifier
 * ({@code kid}).
 */
public interface JwksKeyProvider {

    /**
     * Resolves the public key for the specified {@code kid}.
     *
     * @param kid the key identifier from the JWT header
     * @return the resolved {@link PublicKey}
     * @throws UnknownKeyIdException if the key cannot be found after reload
     */
    PublicKey getKey(String kid);
}
