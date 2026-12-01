package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Builds and verifies the HS256 JWS of a per-job token.
 */
public final class JobTokenCodec {

    /** Value of the aud claim. */
    public static final String AUDIENCE = "sandbox-grader-job";

    /** Value of the typ header. */
    private static final String TYPE = "sandbox-job+jwt";
    /** Value of the alg header. */
    private static final String ALG = "HS256";
    /** JCA algorithm name. */
    private static final String MAC_ALGORITHM = "HmacSHA256";
    /** Longest token accepted. */
    private static final int MAX_LENGTH = 1024;
    /** Three unpadded base64url parts. */
    private static final Pattern SHAPE = Pattern.compile("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");
    /** Prefix of the sub claim. */
    private static final String SUB_PREFIX = "job:";
    /** Parts of a compact JWS. */
    private static final int PARTS = 3;

    /** Token configuration. */
    private final JobTokenProperties properties;
    /** Decoded keys by kid. */
    private final Map<String, byte[]> keys;
    /** JSON mapper. */
    private final ObjectMapper mapper;
    /** Time source. */
    private final Clock clock;

    /**
     * @param config token configuration
     * @param jsonMapper JSON mapper
     * @param timeSource time source
     */
    public JobTokenCodec(final JobTokenProperties config, final ObjectMapper jsonMapper, final Clock timeSource) {
        this.properties = config;
        this.keys = config.keyring();
        this.mapper = jsonMapper;
        this.clock = timeSource;
    }

    /**
     * @param claims claims to sign
     * @return the compact JWS
     */
    public String sign(final JobTokenClaims claims) {
        final Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", ALG);
        header.put("typ", TYPE);
        header.put("kid", properties.activeKeyId());
        final Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("iss", properties.issuer());
        payload.put("aud", AUDIENCE);
        payload.put("sub", SUB_PREFIX + claims.jobId());
        payload.put("job_id", claims.jobId());
        payload.put("jti", claims.jti().toString());
        payload.put("iat", claims.issuedAt().getEpochSecond());
        payload.put("nbf", claims.issuedAt().getEpochSecond());
        payload.put("exp", claims.expiresAt().getEpochSecond());
        try {
            final String input = encode(mapper.writeValueAsBytes(header)) + "."
                    + encode(mapper.writeValueAsBytes(payload));
            return input + "." + encode(hmac(keys.get(properties.activeKeyId()), input));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize the job token", e);
        }
    }

    /**
     * @param token compact JWS
     * @return the verified claims
     * @throws InvalidJobTokenException if the token is not valid
     */
    public JobTokenClaims verify(final String token) {
        if (token == null || token.length() > MAX_LENGTH || !SHAPE.matcher(token).matches()) {
            throw new InvalidJobTokenException("Malformed job token");
        }
        final String[] parts = token.split("\\.");
        try {
            final JsonNode header = mapper.readTree(Base64.getUrlDecoder().decode(parts[0]));
            final byte[] key = keys.get(header.path("kid").asText());
            if (parts.length != PARTS || !ALG.equals(header.path("alg").asText())
                    || !TYPE.equals(header.path("typ").asText()) || key == null) {
                throw new InvalidJobTokenException("Unsupported job token header");
            }
            final byte[] expected = hmac(key, parts[0] + "." + parts[1]);
            if (!MessageDigest.isEqual(expected, Base64.getUrlDecoder().decode(parts[2]))) {
                throw new InvalidJobTokenException("Invalid job token signature");
            }
            return claimsOf(mapper.readTree(Base64.getUrlDecoder().decode(parts[1])));
        } catch (IllegalArgumentException | DateTimeException | java.io.IOException e) {
            throw new InvalidJobTokenException("Malformed job token", e);
        }
    }

    private JobTokenClaims claimsOf(final JsonNode json) {
        final long jobId = json.path("job_id").asLong();
        final Instant issuedAt = Instant.ofEpochSecond(requiredSeconds(json, "iat"));
        final Instant notBefore = Instant.ofEpochSecond(requiredSeconds(json, "nbf"));
        final Instant expiresAt = Instant.ofEpochSecond(requiredSeconds(json, "exp"));
        final Duration skew = properties.clockSkew();
        final Instant now = clock.instant();
        if (!properties.issuer().equals(json.path("iss").asText())
                || !AUDIENCE.equals(json.path("aud").asText())
                || !(SUB_PREFIX + jobId).equals(json.path("sub").asText())
                || jobId <= 0) {
            throw new InvalidJobTokenException("Unexpected job token claims");
        }
        if (!now.minus(skew).isBefore(expiresAt)) {
            throw new JobTokenExpiredException("Job token has expired");
        }
        if (now.plus(skew).isBefore(notBefore)) {
            throw new InvalidJobTokenException("Job token is not valid yet");
        }
        return new JobTokenClaims(UUID.fromString(json.path("jti").asText()), jobId, issuedAt, expiresAt);
    }

    private static long requiredSeconds(final JsonNode json, final String claim) {
        final JsonNode value = json.path(claim);
        if (!value.isIntegralNumber()) {
            throw new InvalidJobTokenException("Missing or non-numeric claim " + claim);
        }
        return value.asLong();
    }

    private static byte[] hmac(final byte[] key, final String data) {
        try {
            final Mac mac = Mac.getInstance(MAC_ALGORITHM);
            mac.init(new SecretKeySpec(key, MAC_ALGORITHM));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC is not available", e);
        }
    }

    private static String encode(final byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
