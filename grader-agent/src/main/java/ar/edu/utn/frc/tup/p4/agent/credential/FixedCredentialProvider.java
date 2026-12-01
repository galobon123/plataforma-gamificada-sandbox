package ar.edu.utn.frc.tup.p4.agent.credential;

/** Always returns the same token; for tests, never selected from the environment. */
public final class FixedCredentialProvider implements CredentialProvider {

    /** The token handed out on every call. */
    private final BearerToken fixed;

    /**
     * Creates the provider.
     *
     * @param token the token, not blank
     */
    public FixedCredentialProvider(String token) {
        this.fixed = new BearerToken(token);
    }

    @Override
    public BearerToken token() {
        return fixed;
    }
}
