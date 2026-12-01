package ar.edu.utn.frc.tup.p4.agent.credential;

/** Source of the bearer token the agent attaches to each call. */
public interface CredentialProvider {

    /**
     * Returns the token for the next call; ask again for every call.
     *
     * @return the token
     * @throws CredentialException if no token can be obtained
     */
    BearerToken token() throws CredentialException;
}
