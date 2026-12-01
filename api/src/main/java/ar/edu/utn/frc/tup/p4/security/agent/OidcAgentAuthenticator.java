package ar.edu.utn.frc.tup.p4.security.agent;

import ar.edu.utn.frc.tup.p4.security.agent.oidc.InvalidTokenException;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.OidcToken;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.OidcTokenValidator;
import org.springframework.stereotype.Component;

/**
 * Authenticates the agent with the GitHub Actions OIDC token: the validator
 * checks signature, audience, repository, ref and workflow; this adapter only
 * extracts the identity of the run.
 */
@Component
public final class OidcAgentAuthenticator implements AgentAuthenticator {

    /** Validates the signed token. */
    private final OidcTokenValidator validator;

    /**
     * @param tokenValidator validates the OIDC token
     */
    public OidcAgentAuthenticator(final OidcTokenValidator tokenValidator) {
        this.validator = tokenValidator;
    }

    @Override
    public AgentIdentity authenticate(final String authorizationHeader) {
        final String rawToken = BearerHeader.tokenOf(authorizationHeader);
        if (rawToken == null) {
            throw new InvalidTokenException("Authorization header must use the Bearer scheme");
        }
        if (rawToken.isEmpty()) {
            throw new InvalidTokenException("Token must not be blank after the Bearer scheme");
        }
        final OidcToken token = validator.validate(rawToken);
        if (token.runId() == null || token.runId().isBlank()) {
            throw new InvalidTokenException("Token has no run_id claim");
        }
        return new AgentIdentity(token.runId(), parseAttempt(token.runAttempt()));
    }

    private static int parseAttempt(final String runAttempt) {
        try {
            final int attempt = Integer.parseInt(runAttempt == null ? "" : runAttempt.trim());
            if (attempt < AgentIdentity.FIRST_ATTEMPT) {
                throw new InvalidTokenException("run_attempt claim must be positive");
            }
            return attempt;
        } catch (NumberFormatException ex) {
            throw new InvalidTokenException("Token has no valid run_attempt claim", ex);
        }
    }
}
