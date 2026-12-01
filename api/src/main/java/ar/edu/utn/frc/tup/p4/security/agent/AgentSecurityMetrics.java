package ar.edu.utn.frc.tup.p4.security.agent;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.Set;

/**
 * Micrometer metrics for agent security rejections (issue #405).
 * Registers and increments counters for rate limiting and token authentication rejections.
 * Enforces a strictly closed set of cause tags without personal data to protect tag cardinality.
 */
@Component
public class AgentSecurityMetrics {

    /** Micrometer counter name for agent rate limit rejections. */
    public static final String RATE_LIMITED = "security.agent.rate_limited";

    /** Micrometer counter name for agent token rejections. */
    public static final String TOKEN_REJECTED = "security.agent.token_rejected";

    /** Tag key for the rejection cause. */
    public static final String TAG_CAUSE = "cause";

    /** Cause for requests missing an authorization header on protected routes. */
    public static final String CAUSE_MISSING_TOKEN = "missing_token";

    /** Cause for invalid or malformed tokens. */
    public static final String CAUSE_INVALID = "invalid";

    /** Cause for explicitly revoked tokens. */
    public static final String CAUSE_REVOKED = "revoked";

    /** Cause for expired tokens. */
    public static final String CAUSE_EXPIRED = "expired";

    /** Cause for tokens that were already consumed. */
    public static final String CAUSE_ALREADY_USED = "already_used";

    /** Cause for tokens referencing an unknown signing key ID. */
    public static final String CAUSE_UNKNOWN_KEY = "unknown_key";

    /** Cause for failures reaching the JWKS key provider. */
    public static final String CAUSE_JWKS_UNAVAILABLE = "jwks_unavailable";

    /** Closed set of permissible cause tag values to avoid cardinality explosion. */
    private static final Set<String> ALLOWED_CAUSES = Set.of(
            CAUSE_MISSING_TOKEN,
            CAUSE_INVALID,
            CAUSE_REVOKED,
            CAUSE_EXPIRED,
            CAUSE_ALREADY_USED,
            CAUSE_UNKNOWN_KEY,
            CAUSE_JWKS_UNAVAILABLE
    );

    /** The underlying Micrometer registry. */
    private final MeterRegistry registry;

    /** Pre-registered counter for rate limited requests. */
    private final Counter rateLimitedCounter;

    /**
     * Constructs the agent security metrics component and initializes registered meters.
     *
     * @param meterRegistry the Micrometer registry to record metrics with
     */
    public AgentSecurityMetrics(final MeterRegistry meterRegistry) {
        this.registry = Objects.requireNonNull(meterRegistry, "registry must not be null");
        this.rateLimitedCounter = Counter.builder(RATE_LIMITED)
                .description("Number of agent requests rejected due to rate limiting")
                .register(registry);
    }

    /**
     * Increments the rate limited counter ({@code security.agent.rate_limited}).
     */
    public void recordRateLimited() {
        rateLimitedCounter.increment();
    }

    /**
     * Increments the token rejection counter ({@code security.agent.token_rejected})
     * with the specified closed-cardinality cause.
     *
     * @param cause the closed rejection cause
     * @throws NullPointerException if cause is null
     * @throws IllegalArgumentException if cause is blank or not in the allowed closed set
     */
    public void recordTokenRejected(final String cause) {
        Objects.requireNonNull(cause, "cause must not be null");
        if (cause.isBlank()) {
            throw new IllegalArgumentException("cause must not be blank");
        }
        if (!ALLOWED_CAUSES.contains(cause)) {
            throw new IllegalArgumentException("Unrecognized cause: " + cause + ". Allowed: " + ALLOWED_CAUSES);
        }
        Counter.builder(TOKEN_REJECTED)
                .tag(TAG_CAUSE, cause)
                .description("Number of agent token rejections by cause")
                .register(registry)
                .increment();
    }
}
