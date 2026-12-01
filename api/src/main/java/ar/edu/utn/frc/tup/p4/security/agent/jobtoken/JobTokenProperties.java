package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * @param issuer iss claim
 * @param ttl token lifetime
 * @param clockSkew nbf/exp tolerance
 * @param activeKeyId kid used to sign
 * @param keys text kid:base64,kid:base64
 * @param purgeGrace how long an expired row is kept
 * @param maxTtl longest lifetime a token may be issued with or accepted at; a token sized by a run budget never
 *        exceeds it
 * @param queueMargin time added to a run budget so the queue wait before the build starts does not eat into it
 */
@ConfigurationProperties(prefix = "app.security.agent-job-token")
public record JobTokenProperties(
        @DefaultValue("sandbox-service") String issuer,
        @DefaultValue("PT15M") Duration ttl,
        @DefaultValue("PT30S") Duration clockSkew,
        String activeKeyId,
        String keys,
        @DefaultValue("PT24H") Duration purgeGrace,
        @DefaultValue("PT1H") Duration maxTtl,
        @DefaultValue("PT10M") Duration queueMargin) {

    /** Minimum ttl. */
    private static final Duration MIN_TTL = Duration.ofMinutes(1);
    /** Maximum ttl. */
    private static final Duration MAX_TTL = Duration.ofHours(1);
    /** Ceiling of {@code max-ttl}. */
    private static final Duration MAX_TTL_CEILING = Duration.ofHours(2);
    /** Ceiling of {@code queue-margin}. */
    private static final Duration MAX_QUEUE_MARGIN = Duration.ofHours(1);
    /** Maximum clock skew. */
    private static final Duration MAX_SKEW = Duration.ofMinutes(2);
    /** Minimum key length in bytes. */
    private static final int MIN_KEY_BYTES = 32;
    /** Property prefix used in error messages. */
    private static final String PREFIX = "app.security.agent-job-token.";

    /**
     * Validates the configuration. The bean only exists when enabled.
     */
    public JobTokenProperties {
        if (ttl == null || ttl.compareTo(MIN_TTL) < 0 || ttl.compareTo(MAX_TTL) > 0) {
            throw new IllegalArgumentException(PREFIX + "ttl must be between PT1M and PT1H");
        }
        if (maxTtl == null || maxTtl.compareTo(ttl) < 0 || maxTtl.compareTo(MAX_TTL_CEILING) > 0) {
            throw new IllegalArgumentException(PREFIX + "max-ttl must be between ttl and PT2H");
        }
        if (queueMargin == null || queueMargin.isNegative() || queueMargin.compareTo(MAX_QUEUE_MARGIN) > 0) {
            throw new IllegalArgumentException(PREFIX + "queue-margin must be between 0 and PT1H");
        }
        if (clockSkew == null || clockSkew.isNegative() || clockSkew.compareTo(MAX_SKEW) > 0) {
            throw new IllegalArgumentException(PREFIX + "clock-skew must be between 0 and PT2M");
        }
        if (activeKeyId == null || activeKeyId.isBlank()) {
            throw new IllegalArgumentException(PREFIX + "active-key-id must not be blank");
        }
        if (!parse(keys).containsKey(activeKeyId)) {
            throw new IllegalArgumentException(PREFIX + "active-key-id is not one of the keys");
        }
    }

    /**
     * @return the decoded keys by kid
     */
    public Map<String, byte[]> keyring() {
        return parse(keys);
    }

    /**
     * @return a representation without the keys
     */
    @Override
    public String toString() {
        return "JobTokenProperties{activeKeyId='" + activeKeyId + "', keys='***'}";
    }

    private static Map<String, byte[]> parse(final String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException(PREFIX + "keys must not be blank");
        }
        final Map<String, byte[]> result = new LinkedHashMap<>();
        for (final String entry : text.split(",")) {
            final int colon = entry.indexOf(':');
            if (colon <= 0) {
                throw new IllegalArgumentException(PREFIX + "keys entries must look like kid:base64");
            }
            result.put(entry.substring(0, colon).trim(), decode(entry.substring(colon + 1).trim()));
        }
        return result;
    }

    private static byte[] decode(final String base64) {
        final byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(PREFIX + "keys contains invalid base64", e);
        }
        if (bytes.length < MIN_KEY_BYTES) {
            throw new IllegalArgumentException(PREFIX + "keys must hold at least 32 bytes per key");
        }
        return bytes;
    }
}
