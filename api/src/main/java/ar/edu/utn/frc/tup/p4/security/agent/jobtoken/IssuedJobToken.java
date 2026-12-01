package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import java.time.Instant;

/**
 * A freshly issued token.
 *
 * @param value the compact JWS, a secret
 * @param tokenId the jti
 * @param expiresAt exp
 */
public record IssuedJobToken(String value, String tokenId, Instant expiresAt) {

    /**
     * @return a representation without the token value
     */
    @Override
    public String toString() {
        return "IssuedJobToken[tokenId=" + tokenId + ", expiresAt=" + expiresAt + "]";
    }
}
