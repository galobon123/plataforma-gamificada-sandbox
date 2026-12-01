package ar.edu.utn.frc.tup.p4.security.agent;

import java.io.Serial;

/**
 * A grading job went over its request limit on the agent routes (HU-3.1-T10).
 */
public final class AgentRateLimitedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /** Seconds until the job's window frees up. */
    private final long retryAfterSeconds;

    /**
     * @param seconds seconds until the job's window frees up
     */
    public AgentRateLimitedException(final long seconds) {
        super("Agent request limit reached for this grading job");
        this.retryAfterSeconds = seconds;
    }

    /**
     * @return seconds until the job's window frees up
     */
    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
