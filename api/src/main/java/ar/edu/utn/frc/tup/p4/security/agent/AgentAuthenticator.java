package ar.edu.utn.frc.tup.p4.security.agent;

/**
 * Authenticates the caller of the agent routes from its Authorization header.
 * The module never reads the gateway's {@code X-*} headers: the only proof of
 * who calls is the token the CI provider signed. Which CI (GitHub Actions OIDC
 * today, a Jenkins token in HU-5.6) is an implementation detail of this port.
 */
public interface AgentAuthenticator {

    /**
     * @param authorizationHeader the raw {@code Authorization} header value
     * @return the identity of the calling run
     * @throws RuntimeException when the header is not a valid token
     */
    AgentIdentity authenticate(String authorizationHeader);

    /**
     * Authenticates knowing which route is called, so a token can be tied to its job.
     *
     * @param authorizationHeader the raw {@code Authorization} header value
     * @param call the route being called
     * @return the identity of the calling run
     * @throws RuntimeException when the header is not a valid token for that call
     */
    default AgentIdentity authenticate(final String authorizationHeader, final AgentCall call) {
        return authenticate(authorizationHeader);
    }
}
