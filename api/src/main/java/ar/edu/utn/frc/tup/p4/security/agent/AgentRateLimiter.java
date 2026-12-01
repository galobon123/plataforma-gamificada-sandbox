package ar.edu.utn.frc.tup.p4.security.agent;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

// In memory and per instance: with N replicas the effective limit is N times
// the configured one. Enough to stop a runaway CI loop on one job; a shared
// store (Redis) is not worth it for that.
/**
 * Fixed-window request limit per grading job (HU-3.1-T10). The key is the job
 * id of the route, never the client address: behind the gateway every request
 * comes from the gateway, so an address key would be one global limit.
 */
public final class AgentRateLimiter {

    /** Milliseconds per second, to round the retry delay up. */
    private static final long MILLIS_PER_SECOND = 1000L;

    /** Requests allowed per job in one window. */
    private final int maxRequests;

    /** Length of the window. */
    private final Duration window;

    /** Time source. */
    private final Clock clock;

    /** Last time the map was swept for expired windows. */
    private final AtomicReference<Instant> lastSweep;

    /** Current window per job id. */
    private final Map<Long, Window> windows = new ConcurrentHashMap<>();

    /**
     * @param limit requests allowed per job in one window, positive
     * @param windowLength length of the window, positive
     * @param timeSource time source
     */
    public AgentRateLimiter(final int limit, final Duration windowLength, final Clock timeSource) {
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive, got " + limit);
        }
        if (windowLength == null || windowLength.isNegative() || windowLength.isZero()) {
            throw new IllegalArgumentException("windowLength must be positive, got " + windowLength);
        }
        this.maxRequests = limit;
        this.window = windowLength;
        this.clock = timeSource;
        this.lastSweep = new AtomicReference<>(timeSource.instant());
    }

    /**
     * Counts one request of the job.
     *
     * @param jobId the job id of the route
     * @return whether the request is allowed and, if not, the seconds to wait
     */
    public Decision tryAcquire(final long jobId) {
        final Instant now = clock.instant();
        final Instant last = lastSweep.get();
        if (!now.isBefore(last.plus(window)) && lastSweep.compareAndSet(last, now)) {
            windows.values().removeIf(current -> current.isExpired(now, window));
        }
        final Window updated = windows.compute(jobId, (id, current) ->
                current == null || current.isExpired(now, window)
                        ? new Window(now, 1)
                        : current.next(maxRequests));
        if (updated.count() <= maxRequests) {
            return Decision.allow();
        }
        final long waitMillis = Duration.between(now, updated.start().plus(window)).toMillis();
        return Decision.reject(Math.max(1L, (waitMillis + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND));
    }

    /**
     * @return how many jobs have a live window
     */
    int trackedJobs() {
        return windows.size();
    }

    /**
     * Seeds a window for testing.
     *
     * @param jobId the job id
     * @param windowToSeed the window to store
     */
    void seedWindow(final long jobId, final Window windowToSeed) {
        windows.put(jobId, windowToSeed);
    }

    /**
     * Window of a job for testing assertions.
     *
     * @param jobId the job id
     * @return the tracked window, or null
     */
    Window trackedWindow(final long jobId) {
        return windows.get(jobId);
    }

    /**
     * Outcome of one request.
     *
     * @param allowed whether the request may go on
     * @param retryAfterSeconds seconds until the window frees up; 0 when allowed
     */
    public record Decision(boolean allowed, long retryAfterSeconds) {

        static Decision allow() {
            return new Decision(true, 0L);
        }

        static Decision reject(final long retryAfterSeconds) {
            return new Decision(false, retryAfterSeconds);
        }
    }

    /**
     * Window of one job.
     *
     * @param start when the window opened
     * @param count requests counted in it, as a long so limit + 1 never wraps
     */
    record Window(Instant start, long count) {

        boolean isExpired(final Instant now, final Duration length) {
            return !now.isBefore(start.plus(length));
        }

        Window next(final int limit) {
            final long nextCount = count >= limit ? limit + 1L : count + 1;
            return new Window(start, nextCount);
        }
    }
}
