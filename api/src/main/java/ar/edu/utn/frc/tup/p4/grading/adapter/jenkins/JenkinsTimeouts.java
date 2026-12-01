package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Jenkins HTTP timeouts and queue waits, prefix of {@link JenkinsProperties}.
 * @param connectTimeout connection timeout
 * @param requestTimeout request timeout
 * @param queueWait longest wait for a build number inside one dispatch
 * @param queuePollInterval pause between two reads of the queue item
 * @param maxQueueAge longest wait of an item in the queue before it is cancelled
 */
@ConfigurationProperties(prefix = "app.jenkins")
public record JenkinsTimeouts(
        @DefaultValue("PT5S") Duration connectTimeout,
        @DefaultValue("PT10S") Duration requestTimeout,
        @DefaultValue("PT3S") Duration queueWait,
        @DefaultValue("PT0.5S") Duration queuePollInterval,
        @DefaultValue("PT3M") Duration maxQueueAge) {

    /**
     * Rejects non-positive durations.
     */
    public JenkinsTimeouts {
        requirePositive(connectTimeout, "connect-timeout");
        requirePositive(requestTimeout, "request-timeout");
        requirePositive(queueWait, "queue-wait");
        requirePositive(queuePollInterval, "queue-poll-interval");
        requirePositive(maxQueueAge, "max-queue-age");
    }

    private static void requirePositive(final Duration value, final String property) {
        if (value == null || !value.isPositive()) {
            throw new IllegalArgumentException("app.jenkins." + property + " must be positive");
        }
    }
}
