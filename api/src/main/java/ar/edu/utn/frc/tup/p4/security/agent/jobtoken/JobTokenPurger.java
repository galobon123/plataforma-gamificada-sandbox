package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Clock;
import java.time.Duration;

/**
 * Deletes long-expired token rows.
 */
public final class JobTokenPurger {

    /** Logger. */
    private static final Logger LOG = LoggerFactory.getLogger(JobTokenPurger.class);

    /** Token registry. */
    private final JobTokenStore store;
    /** How long an expired row is kept. */
    private final Duration grace;
    /** Time source. */
    private final Clock clock;

    /**
     * @param tokenStore token registry
     * @param properties token configuration
     * @param timeSource time source
     */
    public JobTokenPurger(final JobTokenStore tokenStore, final JobTokenProperties properties,
                          final Clock timeSource) {
        this.store = tokenStore;
        this.grace = properties.purgeGrace();
        this.clock = timeSource;
    }

    /**
     * Deletes the rows expired before the grace period.
     */
    @Scheduled(fixedDelayString = "${app.security.agent-job-token.purge-delay-ms}")
    public void purge() {
        final int deleted = store.purgeExpired(clock.instant().minus(grace));
        LOG.debug("Purged {} expired job token rows", deleted);
    }
}
