package ar.edu.utn.frc.tup.p4.security.agent;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

// A healthy run makes about four requests per job (manifest, source, tests,
// result) plus the gateway's GET retries: the default only stops a runaway loop.
/**
 * Request limit per grading job on the agent routes (HU-3.1-T10).
 *
 * @param maxRequests requests allowed per job in one window, positive
 * @param windowSeconds length of the window in seconds, positive
 */
@ConfigurationProperties(prefix = "app.security.agent-rate-limit")
public record AgentRateLimitProperties(
        @DefaultValue("20") int maxRequests,
        @DefaultValue("60") int windowSeconds) {

    /**
     * Validates both values.
     */
    public AgentRateLimitProperties {
        if (maxRequests <= 0) {
            throw new IllegalArgumentException(
                    "app.security.agent-rate-limit.max-requests must be positive, got " + maxRequests);
        }
        if (windowSeconds <= 0) {
            throw new IllegalArgumentException(
                    "app.security.agent-rate-limit.window-seconds must be positive, got " + windowSeconds);
        }
    }

    /**
     * @return the window as a duration
     */
    public Duration window() {
        return Duration.ofSeconds(windowSeconds);
    }
}
