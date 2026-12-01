package ar.edu.utn.frc.tup.p4.grading.domain.port;

import java.time.Duration;

/**
 * The dispatch is still under way (a live lease or a queued CI item), so
 * the caller waits without spending a retry: these waits end by themselves.
 */
public class DispatchInProgressException extends TransientDispatchException {

    private static final long serialVersionUID = 1L;

    /** Estimated wait duration until the lease or queued item clears. */
    private final Duration waitDuration;

    /**
     * Creates the exception with a message.
     *
     * @param message the wait description
     */
    public DispatchInProgressException(final String message) {
        this(message, (Duration) null);
    }

    /**
     * Creates the exception with a message and estimated wait duration (#440).
     *
     * @param message the wait description
     * @param wait estimated wait duration
     */
    public DispatchInProgressException(final String message, final Duration wait) {
        super(message);
        this.waitDuration = wait;
    }

    /**
     * Creates the exception with a message and a cause.
     *
     * @param message the wait description
     * @param cause the underlying failure
     */
    public DispatchInProgressException(final String message, final Throwable cause) {
        this(message, cause, null);
    }

    /**
     * Creates the exception with a message, a cause and estimated wait duration (#440).
     *
     * @param message the wait description
     * @param cause the underlying failure
     * @param wait estimated wait duration
     */
    public DispatchInProgressException(final String message, final Throwable cause, final Duration wait) {
        super(message, cause);
        this.waitDuration = wait;
    }

    /**
     * @return estimated wait duration until the lease or queue clears, or null
     */
    public Duration getWaitDuration() {
        return waitDuration;
    }
}
