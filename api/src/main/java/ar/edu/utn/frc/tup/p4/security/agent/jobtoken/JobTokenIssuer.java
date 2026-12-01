package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Issues and revokes per-job tokens. Never logs the token itself.
 */
public final class JobTokenIssuer {

    /** Operator-facing log. */
    private static final Logger LOG = LoggerFactory.getLogger(JobTokenIssuer.class);

    /** Token signer. */
    private final JobTokenCodec codec;
    /** Token registry. */
    private final JobTokenStore store;
    /** Transaction boundary. */
    private final TransactionTemplate tx;
    /** Default token lifetime. */
    private final Duration ttl;
    /** Longest token lifetime. */
    private final Duration maxTtl;
    /** Added to a run budget to size a token. */
    private final Duration queueMargin;
    /** Time source. */
    private final Clock clock;

    /**
     * @param tokenCodec token signer
     * @param tokenStore token registry
     * @param transaction transaction boundary
     * @param properties token configuration
     * @param timeSource time source
     */
    public JobTokenIssuer(final JobTokenCodec tokenCodec, final JobTokenStore tokenStore,
                          final TransactionTemplate transaction, final JobTokenProperties properties,
                          final Clock timeSource) {
        this.codec = tokenCodec;
        this.store = tokenStore;
        this.tx = transaction;
        this.ttl = properties.ttl();
        this.maxTtl = properties.maxTtl();
        this.queueMargin = properties.queueMargin();
        this.clock = timeSource;
    }

    /**
     * Revokes the unused tokens of the job and registers a new one.
     *
     * @param jobId job the token is bound to
     * @return the issued token
     * @throws IllegalArgumentException if the job id is not positive
     */
    public IssuedJobToken issue(final long jobId) {
        return issueWithLifetime(jobId, ttl);
    }

    /**
     * Like {@link #issue(long)} for a job that runs longer than the default lifetime: the token lasts the run
     * budget plus the configured queue margin, never less than the configured {@code ttl} and never more than
     * {@code max-ttl}.
     *
     * @param jobId job the token is bound to
     * @param runBudget the longest the job's run may take
     * @return the issued token
     * @throws IllegalArgumentException if the job id is not positive
     */
    public IssuedJobToken issueForRun(final long jobId, final Duration runBudget) {
        final Duration wanted = runBudget.plus(queueMargin);
        final Duration lifetime = wanted.compareTo(ttl) < 0 ? ttl : wanted.compareTo(maxTtl) > 0 ? maxTtl : wanted;
        if (wanted.compareTo(maxTtl) > 0) {
            // The run may outlive its token: tell the operator, who can raise max-ttl or lower the component cap.
            LOG.warn("Job {} token lifetime clamped: wanted {} (run budget plus queue margin), max-ttl {}",
                    jobId, wanted, maxTtl);
        }
        return issueWithLifetime(jobId, lifetime);
    }

    private IssuedJobToken issueWithLifetime(final long jobId, final Duration lifetime) {
        if (jobId <= 0) {
            throw new IllegalArgumentException("jobId must be positive");
        }
        final Instant now = clock.instant();
        final JobTokenClaims claims = new JobTokenClaims(UUID.randomUUID(), jobId, now, now.plus(lifetime));
        final String jwt = codec.sign(claims);
        tx.executeWithoutResult(status -> {
            store.revokeUnusedFor(jobId, now);
            store.insert(new StoredJobToken(claims.jti(), jobId, now, claims.expiresAt(), null, null));
        });
        return new IssuedJobToken(jwt, claims.jti().toString(), claims.expiresAt());
    }

    /**
     * Revokes every token of the job, used or not.
     *
     * @param jobId job whose tokens are revoked
     */
    public void revoke(final long jobId) {
        store.revokeAllFor(jobId, clock.instant());
    }

    /**
     * @param jobId job
     * @return ids of the tokens of the job not revoked yet; a caller captures them to revoke exactly those later
     */
    public List<UUID> activeTokenIds(final long jobId) {
        return store.findLiveIdsFor(jobId);
    }

    /**
     * Revokes only the given tokens, used or not. A token issued for the same job after they were captured
     * stays valid.
     *
     * @param tokenIds ids captured with {@link #activeTokenIds(long)}
     */
    public void revoke(final Collection<UUID> tokenIds) {
        store.revokeByIds(tokenIds, clock.instant());
    }
}
