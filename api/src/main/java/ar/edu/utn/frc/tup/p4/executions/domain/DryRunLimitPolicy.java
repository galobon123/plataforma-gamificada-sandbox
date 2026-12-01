package ar.edu.utn.frc.tup.p4.executions.domain;

import ar.edu.utn.frc.tup.p4.executions.domain.port.ChallengeDryRunStorage;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Domain policy enforcing rate and in-flight limits per challenge (HU-9.4-T1).
 */
public final class DryRunLimitPolicy {

    /** Storage and coordination port. */
    private final ChallengeDryRunStorage storage;

    /** Configured limit parameters. */
    private final DryRunLimitConfig config;

    /** Time source for deterministic evaluation. */
    private final Clock clock;

    /**
     * @param challengeStorage the storage and locking port
     * @param limitConfig configuration parameters
     * @param timeSource clock for instant calculations
     */
    public DryRunLimitPolicy(final ChallengeDryRunStorage challengeStorage,
                             final DryRunLimitConfig limitConfig,
                             final Clock timeSource) {
        this.storage = Objects.requireNonNull(challengeStorage, "challengeStorage");
        this.config = Objects.requireNonNull(limitConfig, "limitConfig");
        this.clock = Objects.requireNonNull(timeSource, "timeSource");
    }

    /** Evaluates challenge limits within the organization.
     * @param challenge challenge tuple
     * @param organizationId owning organization
     * @return whether the dry-run may proceed
     */
    public DryRunLimitDecision evaluate(final ChallengeRef challenge, final UUID organizationId) {
        Objects.requireNonNull(challenge, "challenge");
        storage.acquireChallengeLock(challenge, organizationId);

        final long inFlight = storage.countInFlight(challenge, organizationId);
        if (inFlight >= config.maxInFlight()) {
            final Instant retryAfter = clock.instant().plus(config.inFlightRetryAfter());
            return DryRunLimitDecision.inProgress(retryAfter);
        }

        final Instant now = clock.instant();
        final Instant windowStart = now.minus(config.window());
        final long inWindow = storage.countInWindow(challenge, windowStart, organizationId);
        if (inWindow >= config.maxPerWindow()) {
            final Instant oldest = storage.findOldestInWindow(challenge, windowStart, organizationId)
                    .orElse(windowStart);
            Instant retryAfter = oldest.plus(config.window());
            if (!retryAfter.isAfter(now)) {
                retryAfter = now.plusSeconds(1);
            }
            return DryRunLimitDecision.rateLimited(retryAfter);
        }

        return DryRunLimitDecision.allow();
    }
}
