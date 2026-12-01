package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import ar.edu.utn.frc.tup.p4.security.agent.AgentAuthenticator;
import ar.edu.utn.frc.tup.p4.security.agent.AgentCall;
import ar.edu.utn.frc.tup.p4.security.agent.AgentIdentity;
import ar.edu.utn.frc.tup.p4.security.agent.BearerHeader;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.InvalidTokenException;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.TokenExpiredException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Authenticates the agent with the per-job token. The codec checks the
 * signature, issuer, audience and validity window; this class ties the token
 * to the job of the route and to its registry row. Consuming the token is not
 * done here: it happens only after the claim answered 200.
 */
public final class JobTokenAgentAuthenticator implements AgentAuthenticator {

    /** Fallback run id prefix when no resolver knows the job. */
    private static final String FALLBACK_RUN_PREFIX = "jenkins:job-";

    /** Attempt number of a per-job identity: a token is per job, not per attempt. */
    private static final int ATTEMPT = 1;

    /** Verifies the signed token. */
    private final JobTokenCodec codec;

    /** Registry of issued tokens. */
    private final JobTokenStore store;

    /** Tells the run identity of a job. */
    private final AgentRunIdentityResolver resolver;

    /** Longest lifetime a token may declare. */
    private final Duration maxLifetime;

    /** Tolerance for an issued-at slightly ahead of this clock. */
    private final Duration clockSkew;

    /** Time source. */
    private final Clock clock;

    /**
     * @param tokenCodec verifies the signed token
     * @param tokenStore registry of issued tokens
     * @param runIdentityResolver tells the run identity of a job
     * @param properties token configuration
     * @param timeSource time source
     */
    public JobTokenAgentAuthenticator(final JobTokenCodec tokenCodec, final JobTokenStore tokenStore,
            final AgentRunIdentityResolver runIdentityResolver, final JobTokenProperties properties,
            final Clock timeSource) {
        super();
        this.codec = tokenCodec;
        this.store = tokenStore;
        this.resolver = runIdentityResolver;
        this.maxLifetime = properties.maxTtl();
        this.clockSkew = properties.clockSkew();
        this.clock = timeSource;
    }

    @Override
    public AgentIdentity authenticate(final String authorizationHeader) {
        return authenticate(authorizationHeader, new AgentCall(null, false));
    }

    @Override
    public AgentIdentity authenticate(final String authorizationHeader, final AgentCall call) {
        final JobTokenClaims claims = verify(rawTokenOf(authorizationHeader));
        if (call.jobId() == null || call.jobId() != claims.jobId()) {
            throw new InvalidTokenException("Job token is not bound to the job of the route");
        }
        final StoredJobToken row = store.find(claims.jti())
                .filter(found -> found.jobId() == claims.jobId())
                .orElseThrow(() -> new InvalidTokenException("Job token is not registered"));
        if (row.revokedAt() != null) {
            throw new InvalidTokenException("Job token was revoked");
        }
        if (call.claimRoute() && row.usedAt() != null) {
            throw new TokenAlreadyUsedException("Job token was already used");
        }
        final String runId = resolver.runIdFor(claims.jobId()).orElse(FALLBACK_RUN_PREFIX + claims.jobId());
        return new AgentIdentity(runId, ATTEMPT, claims.jti().toString());
    }

    private JobTokenClaims verify(final String token) {
        final JobTokenClaims claims;
        try {
            claims = codec.verify(token);
        } catch (InvalidJobTokenException ex) {
            throw translate(ex);
        }
        final Instant now = clock.instant();
        if (claims.issuedAt().minus(clockSkew).isAfter(now)) {
            throw new InvalidTokenException("Job token was issued in the future");
        }
        if (Duration.between(claims.issuedAt(), claims.expiresAt()).compareTo(maxLifetime) > 0) {
            throw new InvalidTokenException("Job token lifetime exceeds the maximum");
        }
        return claims;
    }

    private static RuntimeException translate(final InvalidJobTokenException failure) {
        if (failure instanceof JobTokenExpiredException) {
            return new TokenExpiredException(failure.getMessage());
        }
        return new InvalidTokenException(failure.getMessage(), failure);
    }

    private static String rawTokenOf(final String header) {
        final String rawToken = BearerHeader.tokenOf(header);
        if (rawToken == null) {
            throw new InvalidTokenException("Authorization header must use the Bearer scheme");
        }
        return rawToken;
    }
}
