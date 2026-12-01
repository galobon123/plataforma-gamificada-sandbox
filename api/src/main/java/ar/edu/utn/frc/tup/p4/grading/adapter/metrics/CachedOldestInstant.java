package ar.edu.utn.frc.tup.p4.grading.adapter.metrics;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Age gauge source over an "oldest instant" query, cached for a short window
 * so a scrape burst runs one query; a failure is cached too and reads NaN.
 */
final class CachedOldestInstant {

    /** Logger instance for observability warnings. */
    private static final Logger LOG = LoggerFactory.getLogger(CachedOldestInstant.class);

    /** The query; an empty result means no job is in that state. */
    private final Supplier<Optional<Instant>> query;

    /** Time source for the window and the age. */
    private final Clock clock;

    /** How long a result, or a failure, is reused. */
    private final Duration ttl;

    /** What the query reads, for the warning. */
    private final String subject;

    /** Last successful result. */
    private Optional<Instant> cached = Optional.empty();

    /** When the query last ran; null before the first read. */
    private Instant lastFetch;

    /** Whether the last query failed. */
    private boolean lastFailed;

    /**
     * @param oldestQuery query of the oldest instant
     * @param timeSource time source for the window and the age
     * @param window how long a result is reused
     * @param what what the query reads, for the warning
     */
    CachedOldestInstant(final Supplier<Optional<Instant>> oldestQuery, final Clock timeSource,
                        final Duration window, final String what) {
        this.query = oldestQuery;
        this.clock = timeSource;
        this.ttl = window;
        this.subject = what;
    }

    /**
     * @return age in seconds of the oldest instant, 0 if none, NaN on failure
     */
    synchronized double ageSeconds() {
        final Instant now = clock.instant();
        if (lastFetch == null || Duration.between(lastFetch, now).compareTo(ttl) >= 0) {
            refresh(now);
        }
        if (lastFailed) {
            return Double.NaN;
        }
        if (cached.isEmpty()) {
            return 0.0;
        }
        final long seconds = Duration.between(cached.get(), now).getSeconds();
        return seconds < 0 ? 0.0 : (double) seconds;
    }

    private void refresh(final Instant now) {
        lastFetch = now;
        try {
            cached = query.get();
            lastFailed = false;
        } catch (final RuntimeException ex) {
            LOG.warn("Failed to query the oldest {} grading job age: {}", subject, ex.getMessage());
            lastFailed = true;
        }
    }
}
