package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import java.security.PublicKey;
import java.util.Map;

/**
 * Port for fetching public keys from an external JWKS provider.
 */
@FunctionalInterface
public interface JwksFetcher {

    /**
     * Fetches the current set of public keys from the remote JWKS.
     *
     * @return a map of key identifier ({@code kid}) to {@link PublicKey}
     */
    Map<String, PublicKey> fetchKeys();
}
