package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import ar.edu.utn.frc.tup.p4.security.agent.AgentAuthenticator;
import ar.edu.utn.frc.tup.p4.security.agent.AgentCall;
import ar.edu.utn.frc.tup.p4.security.agent.AgentIdentity;
import ar.edu.utn.frc.tup.p4.security.agent.BearerHeader;
import ar.edu.utn.frc.tup.p4.security.agent.OidcAgentAuthenticator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Base64;

/**
 * Sends a token to the authenticator of its kind by the {@code typ} of its
 * JOSE header, read without trusting it. Routing is not a security decision:
 * each verifier demands its own algorithm, issuer and audience, so a token of
 * one kind fails in the other even if it is routed wrong.
 */
public final class DelegatingAgentAuthenticator implements AgentAuthenticator {

    /** The {@code typ} header of a per-job token. */
    private static final String JOB_TOKEN_TYPE = "sandbox-job+jwt";

    /** Authenticates the per-job token. */
    private final AgentAuthenticator jobTokens;

    /** Authenticates the GitHub Actions token. */
    private final AgentAuthenticator oidc;

    /** Reads the JOSE header. */
    private final ObjectMapper mapper;

    /**
     * @param jobTokenAuthenticator authenticator of the per-job token
     * @param oidcAuthenticator authenticator of the GitHub Actions token
     * @param jsonMapper reads the JOSE header
     */
    public DelegatingAgentAuthenticator(final JobTokenAgentAuthenticator jobTokenAuthenticator,
            final OidcAgentAuthenticator oidcAuthenticator, final ObjectMapper jsonMapper) {
        super();
        this.jobTokens = jobTokenAuthenticator;
        this.oidc = oidcAuthenticator;
        this.mapper = jsonMapper;
    }

    @Override
    public AgentIdentity authenticate(final String authorizationHeader) {
        return pick(authorizationHeader).authenticate(authorizationHeader);
    }

    @Override
    public AgentIdentity authenticate(final String authorizationHeader, final AgentCall call) {
        return pick(authorizationHeader).authenticate(authorizationHeader, call);
    }

    private AgentAuthenticator pick(final String header) {
        return JOB_TOKEN_TYPE.equals(typOf(header)) ? jobTokens : oidc;
    }

    private String typOf(final String header) {
        final String rawToken = BearerHeader.tokenOf(header);
        if (rawToken == null) {
            return null;
        }
        final String[] parts = rawToken.split("\\.", -1);
        try {
            final JsonNode jose = mapper.readTree(Base64.getUrlDecoder().decode(parts[0]));
            return jose.path("typ").asText(null);
        } catch (IllegalArgumentException | IOException ex) {
            return null;
        }
    }
}
