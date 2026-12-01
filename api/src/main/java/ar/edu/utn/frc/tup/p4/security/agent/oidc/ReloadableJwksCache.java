package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.security.PublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Thread-safe cache for JWKS public keys that supports on-demand reloading
 * when encountering an unknown {@code kid}, rate-limited by a cooldown.
 */
public final class ReloadableJwksCache implements JwksKeyProvider {

    /** Logger instance for cache operations. */
    private static final Logger LOG = LoggerFactory.getLogger(ReloadableJwksCache.class);

    /** Default cooldown interval between successful reloads (5 s). */
    public static final Duration DEFAULT_COOLDOWN = Duration.ofSeconds(5);
    /** Default failure backoff interval between failed reload attempts (1 s). */
    public static final Duration DEFAULT_FAILURE_BACKOFF = Duration.ofSeconds(1);
    /** Default lock timeout when waiting for another reload (2 s). */
    public static final Duration DEFAULT_LOCK_TIMEOUT = Duration.ofSeconds(2);
    /** Default maximum TTL for cached keys before refresh (15 minutes). */
    public static final Duration DEFAULT_MAX_TTL = Duration.ofMinutes(15);
    /** Maximum length of kid rendered in exception messages and log output. */
    private static final int MAX_KID_LOG_LENGTH = 64;

    /** The remote JWKS fetcher. */
    private final JwksFetcher fetcher;
    /** The minimum interval between consecutive successful remote reloads. */
    private final Duration minRefreshCooldown;
    /** The backoff interval required after a failed or empty reload attempt. */
    private final Duration failureBackoff;
    /** The maximum time callers will wait to acquire the reload lock. */
    private final Duration lockTimeout;
    /** The maximum TTL for cached keys before triggering an eviction reload. */
    private final Duration maxTtl;
    /** In-memory cached keys mapped by key ID held in an atomic reference. */
    private final AtomicReference<Map<String, PublicKey>> cache;
    /** Clock used to measure cooldown and backoff intervals. */
    private final Clock clock;
    /** Lock for synchronizing reload attempts without blocking callers. */
    private final ReentrantLock reloadLock = new ReentrantLock();
    /** Timestamp of the last successful reload. */
    private volatile Instant lastSuccessfulRefresh = Instant.MIN;
    /** Timestamp of the last failed or empty reload attempt. */
    private volatile Instant lastFailureTime = Instant.MIN;

    /**
     * @param targetFetcher the remote key fetcher
     */
    public ReloadableJwksCache(final JwksFetcher targetFetcher) {
        this(targetFetcher, DEFAULT_COOLDOWN, DEFAULT_FAILURE_BACKOFF, DEFAULT_LOCK_TIMEOUT,
                DEFAULT_MAX_TTL, Map.of(), Clock.systemUTC());
    }

    /**
     * @param targetFetcher the remote key fetcher
     * @param cooldownDuration cooldown duration between successful reloads
     */
    public ReloadableJwksCache(final JwksFetcher targetFetcher, final Duration cooldownDuration) {
        this(targetFetcher, cooldownDuration, DEFAULT_FAILURE_BACKOFF, DEFAULT_LOCK_TIMEOUT,
                DEFAULT_MAX_TTL, Map.of(), Clock.systemUTC());
    }

    /**
     * @param targetFetcher the remote key fetcher
     * @param cooldownDuration cooldown duration between successful reloads
     * @param initialKeys initial keys to populate the cache
     * @param timeSource the clock used for time measurement
     */
    public ReloadableJwksCache(final JwksFetcher targetFetcher, final Duration cooldownDuration,
            final Map<String, PublicKey> initialKeys, final Clock timeSource) {
        this(targetFetcher, cooldownDuration, DEFAULT_FAILURE_BACKOFF, DEFAULT_LOCK_TIMEOUT,
                DEFAULT_MAX_TTL, initialKeys, timeSource);
    }

    // Full-parameter constructor for tests and internal customization.
    ReloadableJwksCache(final JwksFetcher targetFetcher, final Duration cooldownDuration,
            final Duration failureBackoffDuration, final Duration lockTimeoutDuration,
            final Duration maxTtlDuration, final Map<String, PublicKey> initialKeys,
            final Clock timeSource) {
        this.fetcher = Objects.requireNonNull(targetFetcher, "targetFetcher must not be null");
        this.minRefreshCooldown = Objects.requireNonNull(cooldownDuration, "cooldownDuration must not be null");
        this.failureBackoff = Objects.requireNonNull(failureBackoffDuration, "failureBackoffDuration must not be null");
        this.lockTimeout = Objects.requireNonNull(lockTimeoutDuration, "lockTimeoutDuration must not be null");
        this.maxTtl = Objects.requireNonNull(maxTtlDuration, "maxTtlDuration must not be null");
        this.clock = Objects.requireNonNull(timeSource, "timeSource must not be null");
        this.cache = new AtomicReference<>(Map.copyOf(
                Objects.requireNonNull(initialKeys, "initialKeys must not be null")));
    }

    /**
     * Loads the keys once, ahead of the first request, so that request does not
     * pay for the download. A failure is only logged: the keys are then fetched
     * lazily as usual.
     */
    public void preload() {
        try {
            final Map<String, PublicKey> keys = fetcher.fetchKeys();
            if (keys != null && !keys.isEmpty()) {
                cache.set(Map.copyOf(keys));
                lastSuccessfulRefresh = clock.instant();
            }
        } catch (final Exception ex) {
            LOG.warn("Could not preload the JWKS keys; they will be fetched on the first request", ex);
        }
    }

    @Override
    public PublicKey getKey(final String kid) {
        if (kid == null || kid.isBlank()) {
            throw new UnknownKeyIdException("Key ID must not be null or blank");
        }

        final PublicKey existingKey = cache.get().get(kid);
        if (existingKey != null && !isTtlExpired()) {
            return existingKey;
        }

        return reloadAndGet(kid, existingKey);
    }

    private boolean isTtlExpired() {
        if (Instant.MIN.equals(lastSuccessfulRefresh)) {
            return false;
        }
        final Duration elapsed = Duration.between(lastSuccessfulRefresh, clock.instant());
        return !elapsed.isNegative() && elapsed.compareTo(maxTtl) >= 0;
    }

    private PublicKey reloadAndGet(final String kid, final PublicKey staleFallbackKey) {
        if (staleFallbackKey != null && isCooldownOrBackoffActive(kid, staleFallbackKey)) {
            return staleFallbackKey;
        }

        final boolean acquired = tryAcquireReloadLock();

        if (!acquired) {
            final PublicKey currentKey = cache.get().get(kid);
            if (currentKey != null) {
                return currentKey;
            }
            if (staleFallbackKey != null) {
                return staleFallbackKey;
            }
            throw new JwksUnavailableException("JWKS reload already in progress for key ID: " + sanitizeKid(kid));
        }

        try {
            final PublicKey keyBeforeReload = cache.get().get(kid);
            if (keyBeforeReload != null && !isTtlExpired()) {
                return keyBeforeReload;
            }

            if (isCooldownOrBackoffActive(kid, staleFallbackKey)) {
                return staleFallbackKey;
            }

            return executeFetchAndStore(kid, staleFallbackKey);
        } finally {
            reloadLock.unlock();
        }
    }

    private boolean tryAcquireReloadLock() {
        try {
            return reloadLock.tryLock(lockTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (final InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new JwksUnavailableException("Interrupted while waiting for JWKS reload lock", ex);
        }
    }

    private boolean isCooldownOrBackoffActive(final String kid, final PublicKey staleFallbackKey) {
        final Instant now = clock.instant();
        if (!Instant.MIN.equals(lastSuccessfulRefresh)) {
            final Duration elapsed = Duration.between(lastSuccessfulRefresh, now);
            if (!elapsed.isNegative() && elapsed.compareTo(minRefreshCooldown) < 0) {
                if (staleFallbackKey != null) {
                    return true;
                }
                throw new UnknownKeyIdException("Unknown key ID: " + sanitizeKid(kid) + " (reload cooldown active)");
            }
        }
        if (!Instant.MIN.equals(lastFailureTime)) {
            final Duration elapsed = Duration.between(lastFailureTime, now);
            if (!elapsed.isNegative() && elapsed.compareTo(failureBackoff) < 0) {
                if (staleFallbackKey != null) {
                    return true;
                }
                throw new JwksUnavailableException("JWKS provider is temporarily unavailable (backoff active)");
            }
        }
        return false;
    }

    private PublicKey executeFetchAndStore(final String kid, final PublicKey staleFallbackKey) {
        final Map<String, PublicKey> refreshedKeys;
        try {
            refreshedKeys = fetcher.fetchKeys();
        } catch (final Exception ex) {
            lastFailureTime = clock.instant();
            LOG.warn("Failed to retrieve remote JWKS keys from provider for key ID: {}", sanitizeKid(kid), ex);
            if (staleFallbackKey != null) {
                LOG.warn("Returning stale cached key for key ID: {} due to provider failure", sanitizeKid(kid));
                return staleFallbackKey;
            }
            throw new JwksUnavailableException("Failed to reload JWKS keys for key ID: " + sanitizeKid(kid), ex);
        }

        final Instant fetchCompletedAt = clock.instant();

        if (refreshedKeys == null || refreshedKeys.isEmpty()) {
            lastFailureTime = fetchCompletedAt;
            LOG.warn("Received empty JWKS keys during reload; preserving existing cached keys");
            if (staleFallbackKey != null) {
                return staleFallbackKey;
            }
        } else {
            cache.set(Map.copyOf(refreshedKeys));
            lastSuccessfulRefresh = fetchCompletedAt;
            lastFailureTime = Instant.MIN;
        }

        final PublicKey keyAfterReload = cache.get().get(kid);
        if (keyAfterReload == null) {
            throw new UnknownKeyIdException("Unknown key ID after JWKS reload: " + sanitizeKid(kid));
        }

        return keyAfterReload;
    }

    private static String sanitizeKid(final String kid) {
        if (kid == null) {
            return "null";
        }
        final String clean = kid.replaceAll("[\\r\\n\\t]", "_");
        if (clean.length() > MAX_KID_LOG_LENGTH) {
            return clean.substring(0, MAX_KID_LOG_LENGTH) + "...";
        }
        return clean;
    }
}
