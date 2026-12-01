package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;
import java.time.Duration;

/**
 * Configuration properties for GitHub Actions OIDC JWKS key cache.
 *
 * @param jwksUri the URI to fetch the JWKS from
 * @param minRefreshCooldownSeconds minimum cooldown seconds between reloads
 * @param cacheTtlSeconds maximum TTL in seconds before key cache reload
 */
@ConfigurationProperties(prefix = "app.security.oidc")
public record JwksProperties(
        @DefaultValue("https://token.actions.githubusercontent.com/.well-known/jwks") URI jwksUri,
        @DefaultValue("5") long minRefreshCooldownSeconds,
        @DefaultValue("900") long cacheTtlSeconds) {

    /** Default JWKS URI for GitHub Actions OIDC. */
    public static final String DEFAULT_JWKS_URI = "https://token.actions.githubusercontent.com/.well-known/jwks";
    /** Default cooldown in seconds. */
    public static final long DEFAULT_COOLDOWN_SECONDS = 5L;
    /** Default cache TTL in seconds (15 minutes). */
    public static final long DEFAULT_CACHE_TTL_SECONDS = 900L;

    /**
     * Compact constructor validating constraints.
     */
    public JwksProperties {
        if (jwksUri == null) {
            throw new IllegalArgumentException("app.security.oidc.jwks-uri must not be null");
        }
        if (minRefreshCooldownSeconds <= 0) {
            throw new IllegalArgumentException(
                    "app.security.oidc.min-refresh-cooldown-seconds must be positive: " + minRefreshCooldownSeconds);
        }
        if (cacheTtlSeconds <= 0) {
            throw new IllegalArgumentException(
                    "app.security.oidc.cache-ttl-seconds must be positive: " + cacheTtlSeconds);
        }
    }

    /**
     * @return the cooldown converted to {@link Duration}
     */
    public Duration minRefreshCooldownDuration() {
        return Duration.ofSeconds(minRefreshCooldownSeconds);
    }

    /**
     * @return the cache TTL converted to {@link Duration}
     */
    public Duration cacheTtlDuration() {
        return Duration.ofSeconds(cacheTtlSeconds);
    }
}
