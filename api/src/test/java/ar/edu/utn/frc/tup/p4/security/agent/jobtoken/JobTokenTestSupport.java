package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

/**
 * Shared fixtures for the job token tests.
 */
final class JobTokenTestSupport {

    /** Fixed instant used by the tests. */
    static final Instant NOW = Instant.parse("2026-10-16T12:00:00Z");

    private JobTokenTestSupport() {
    }

    static Clock fixedClock() {
        return Clock.fixed(NOW, ZoneOffset.UTC);
    }

    static String key(final char fill, final int length) {
        return Base64.getEncoder().encodeToString(String.valueOf(fill).repeat(length).getBytes());
    }

    static JobTokenProperties properties() {
        return properties("k1", "k1:" + key('a', 32));
    }

    static JobTokenProperties properties(final String activeKeyId, final String keys) {
        return new JobTokenProperties("sandbox-service", Duration.ofMinutes(15), Duration.ofSeconds(30),
                activeKeyId, keys, Duration.ofHours(24), Duration.ofHours(1), Duration.ofMinutes(10));
    }

    static JobTokenProperties withTtlAndSkew(final Duration ttl, final Duration skew) {
        return new JobTokenProperties("sandbox-service", ttl, skew,
                "k1", "k1:" + key('a', 32), Duration.ofHours(24), Duration.ofHours(1), Duration.ofMinutes(10));
    }

    static JobTokenProperties withTtlMaxAndMargin(final Duration ttl, final Duration maxTtl, final Duration margin) {
        return new JobTokenProperties("sandbox-service", ttl, Duration.ofSeconds(30),
                "k1", "k1:" + key('a', 32), Duration.ofHours(24), maxTtl, margin);
    }
}
