package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.security.Signature;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;

/**
 * Validates GitHub Actions OIDC tokens against expected properties.
 */
@SuppressWarnings("PMD.GodClass")
public class OidcTokenValidator {

    /** Required token signature algorithm. */
    public static final String REQUIRED_ALGORITHM = "RS256";
    /** Standard Bearer token prefix. */
    private static final String BEARER_PREFIX = "Bearer ";
    /** Expected JWT token components length. */
    private static final int JWT_PARTS_COUNT = 3;
    /** Error message separator literal. */
    private static final String BUT_GOT = " but got ";
    /** Maximum sanitized string length for untrusted claim logging. */
    private static final int MAX_SANITIZED_LENGTH = 64;

    /** Algorithm header field. */
    private static final String ALG_FIELD = "alg";
    /** Key identifier header field. */
    private static final String KID_FIELD = "kid";
    /** Issuer claim field. */
    private static final String ISS_FIELD = "iss";
    /** Audience claim field. */
    private static final String AUD_FIELD = "aud";
    /** Repository claim field. */
    private static final String REPOSITORY_FIELD = "repository";
    /** Git ref branch claim field. */
    private static final String REF_FIELD = "ref";
    /** Job workflow ref claim field. */
    private static final String JOB_WORKFLOW_REF_FIELD = "job_workflow_ref";
    /** Subject claim field. */
    private static final String SUB_FIELD = "sub";
    /** Workflow run ID claim field. */
    private static final String RUN_ID_FIELD = "run_id";
    /** Workflow run attempt claim field. */
    private static final String RUN_ATTEMPT_FIELD = "run_attempt";
    /** Actor username claim field. */
    private static final String ACTOR_FIELD = "actor";
    /** Expiration timestamp claim field. */
    private static final String EXP_FIELD = "exp";
    /** Not before timestamp claim field. */
    private static final String NBF_FIELD = "nbf";
    /** Issued at timestamp claim field. */
    private static final String IAT_FIELD = "iat";
    /** Repository ID claim field. */
    private static final String REPOSITORY_ID_FIELD = "repository_id";
    /** Repository owner ID claim field. */
    private static final String REPOSITORY_OWNER_ID_FIELD = "repository_owner_id";
    /** Triggering event name claim field. */
    private static final String EVENT_NAME_FIELD = "event_name";
    /** Runner environment claim field. */
    private static final String RUNNER_ENVIRONMENT_FIELD = "runner_environment";

    /** Provider for resolving RSA public keys. */
    private final JwksKeyProvider keyProvider;
    /** Configuration properties for expected claims and timing constraints. */
    private final OidcProperties properties;
    /** Jackson JSON object mapper. */
    private final ObjectMapper objectMapper;
    /** Time source for clock and timestamp validation. */
    private final Clock clock;

    /**
     * @param targetKeyProvider the key provider for resolving RSA public keys
     * @param targetProperties the OIDC claims and timing properties
     * @param targetMapper Jackson JSON mapper
     * @param targetClock the time source for expiration validation
     */
    public OidcTokenValidator(final JwksKeyProvider targetKeyProvider,
                              final OidcProperties targetProperties,
                              final ObjectMapper targetMapper,
                              final Clock targetClock) {
        this.keyProvider = Objects.requireNonNull(targetKeyProvider, "targetKeyProvider must not be null");
        this.properties = Objects.requireNonNull(targetProperties, "targetProperties must not be null");
        this.objectMapper = Objects.requireNonNull(targetMapper, "targetMapper must not be null");
        this.clock = Objects.requireNonNull(targetClock, "targetClock must not be null");
    }

    /**
     * Validates a raw JWT string or Authorization header value.
     *
     * @param rawToken the JWT token string or Bearer authorization header
     * @return the verified and parsed {@link OidcToken}
     */
    public OidcToken validate(final String rawToken) {
        final String sanitizedToken = extractBearerToken(rawToken);
        final String[] parts = splitJwtParts(sanitizedToken);

        final JsonNode headerNode = parseBase64Json(parts[0], "header");
        validateHeader(headerNode);

        final String kid = headerNode.path(KID_FIELD).asText();
        final PublicKey publicKey = keyProvider.getKey(kid);

        verifySignature(parts[0], parts[1], parts[2], publicKey);

        final JsonNode payloadNode = parseBase64Json(parts[1], "payload");
        validateTimestamps(payloadNode);
        validateClaims(payloadNode);

        return buildOidcToken(payloadNode);
    }

    private String extractBearerToken(final String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new InvalidTokenException("Token must not be null or blank");
        }
        final String trimmed = rawToken.trim();
        if (trimmed.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            final String tokenAfterBearer = trimmed.substring(BEARER_PREFIX.length()).trim();
            if (tokenAfterBearer.isBlank()) {
                throw new InvalidTokenException("Token must not be blank after Bearer prefix");
            }
            return tokenAfterBearer;
        }
        return trimmed;
    }

    private String[] splitJwtParts(final String token) {
        final String[] parts = token.split("\\.", -1);
        if (parts.length != JWT_PARTS_COUNT) {
            throw new InvalidTokenException("JWT must have 3 parts (header.payload.signature)");
        }
        return parts;
    }

    private JsonNode parseBase64Json(final String base64Url, final String partName) {
        try {
            final byte[] decodedBytes = Base64.getUrlDecoder().decode(base64Url);
            final String json = new String(decodedBytes, StandardCharsets.UTF_8);
            final JsonNode node = objectMapper.readTree(json);
            if (node == null || !node.isObject()) {
                throw new InvalidTokenException("JWT " + partName + " must be a JSON object");
            }
            return node;
        } catch (final IllegalArgumentException | IOException ex) {
            throw new InvalidTokenException("Failed to decode or parse JWT " + partName, ex);
        }
    }

    private void validateHeader(final JsonNode headerNode) {
        final String alg = headerNode.path(ALG_FIELD).asText(null);
        if (!REQUIRED_ALGORITHM.equals(alg)) {
            throw new InvalidTokenException(
                    "Unsupported algorithm: " + sanitize(alg) + ", expected " + REQUIRED_ALGORITHM);
        }
        final String kid = headerNode.path(KID_FIELD).asText(null);
        if (kid == null || kid.isBlank()) {
            throw new InvalidTokenException("Missing or blank 'kid' header parameter");
        }
    }

    private void verifySignature(final String headerPart, final String payloadPart,
                                 final String signaturePart, final PublicKey publicKey) {
        try {
            final byte[] signatureBytes = Base64.getUrlDecoder().decode(signaturePart);
            final byte[] signingInput = (headerPart + "." + payloadPart).getBytes(StandardCharsets.UTF_8);

            final Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initVerify(publicKey);
            signature.update(signingInput);

            if (!signature.verify(signatureBytes)) {
                throw new InvalidTokenException("Token signature verification failed");
            }
        } catch (final IllegalArgumentException | GeneralSecurityException ex) {
            throw new InvalidTokenException("Token signature verification failed", ex);
        }
    }

    private void validateTimestamps(final JsonNode payloadNode) {
        final Instant now = clock.instant();
        final Duration skew = properties.clockSkewDuration();

        validateExpiration(payloadNode, now, skew);
        validateNotBefore(payloadNode, now, skew);
        validateIssuedAt(payloadNode, now, skew);
    }

    private void validateExpiration(final JsonNode payloadNode, final Instant now, final Duration skew) {
        if (!payloadNode.has(EXP_FIELD) || !payloadNode.get(EXP_FIELD).isNumber()
                || !payloadNode.get(EXP_FIELD).canConvertToLong()) {
            throw new InvalidTokenException("Missing or invalid 'exp' claim");
        }
        final Instant expiresAt = toInstantSafe(payloadNode.get(EXP_FIELD).asLong());
        final Instant effectiveExpiration = addDurationSafe(expiresAt, skew);
        if (effectiveExpiration.isBefore(now)) {
            throw new TokenExpiredException("Token expired at: " + expiresAt + " (current time: " + now + ")");
        }
    }

    private void validateNotBefore(final JsonNode payloadNode, final Instant now, final Duration skew) {
        if (!payloadNode.has(NBF_FIELD)) {
            return;
        }
        if (!payloadNode.get(NBF_FIELD).isNumber() || !payloadNode.get(NBF_FIELD).canConvertToLong()) {
            throw new InvalidTokenException("Invalid 'nbf' claim: must be a numeric timestamp");
        }
        final Instant nbf = toInstantSafe(payloadNode.get(NBF_FIELD).asLong());
        final Instant effectiveNbf = subtractDurationSafe(nbf, skew);
        if (effectiveNbf.isAfter(now)) {
            throw new InvalidTokenException("Token is not yet valid (nbf: " + nbf + ")");
        }
    }

    private void validateIssuedAt(final JsonNode payloadNode, final Instant now, final Duration skew) {
        if (!payloadNode.has(IAT_FIELD)) {
            return;
        }
        if (!payloadNode.get(IAT_FIELD).isNumber() || !payloadNode.get(IAT_FIELD).canConvertToLong()) {
            throw new InvalidTokenException("Invalid 'iat' claim: must be a numeric timestamp");
        }
        final Instant iat = toInstantSafe(payloadNode.get(IAT_FIELD).asLong());
        final Instant effectiveIat = subtractDurationSafe(iat, skew);
        if (effectiveIat.isAfter(now)) {
            throw new InvalidTokenException("Token issued in the future (iat: " + iat + ")");
        }
    }

    private Instant toInstantSafe(final long epochSeconds) {
        try {
            return Instant.ofEpochSecond(epochSeconds);
        } catch (final DateTimeException ex) {
            throw new InvalidTokenException("Invalid timestamp value in token claims", ex);
        }
    }

    private Instant addDurationSafe(final Instant instant, final Duration duration) {
        try {
            return instant.plus(duration);
        } catch (final DateTimeException | ArithmeticException ex) {
            throw new InvalidTokenException("Invalid timestamp calculation in token claims", ex);
        }
    }

    private Instant subtractDurationSafe(final Instant instant, final Duration duration) {
        try {
            return instant.minus(duration);
        } catch (final DateTimeException | ArithmeticException ex) {
            throw new InvalidTokenException("Invalid timestamp calculation in token claims", ex);
        }
    }

    private void validateClaims(final JsonNode payloadNode) {
        final String iss = payloadNode.path(ISS_FIELD).asText(null);
        if (!properties.issuer().equals(iss)) {
            throw new InvalidTokenException(
                    "Invalid token issuer: expected " + sanitize(properties.issuer()) + BUT_GOT + sanitize(iss));
        }

        validateAudience(payloadNode.path(AUD_FIELD));

        final String repo = payloadNode.path(REPOSITORY_FIELD).asText(null);
        if (!properties.expectedRepository().equals(repo)) {
            throw new InvalidTokenException(
                    "Invalid repository claim: expected "
                            + sanitize(properties.expectedRepository()) + BUT_GOT + sanitize(repo));
        }

        final String repoId = payloadNode.path(REPOSITORY_ID_FIELD).asText(null);
        if (!properties.expectedRepositoryId().equals(repoId)) {
            throw new InvalidTokenException(
                    "Invalid repository_id claim: expected "
                            + sanitize(properties.expectedRepositoryId()) + BUT_GOT + sanitize(repoId));
        }

        final String repoOwnerId = payloadNode.path(REPOSITORY_OWNER_ID_FIELD).asText(null);
        if (!properties.expectedRepositoryOwnerId().equals(repoOwnerId)) {
            throw new InvalidTokenException(
                    "Invalid repository_owner_id claim: expected "
                            + sanitize(properties.expectedRepositoryOwnerId()) + BUT_GOT + sanitize(repoOwnerId));
        }

        final String ref = payloadNode.path(REF_FIELD).asText(null);
        if (!properties.expectedRef().equals(ref)) {
            throw new InvalidTokenException(
                    "Invalid ref claim: expected "
                            + sanitize(properties.expectedRef()) + BUT_GOT + sanitize(ref));
        }

        final String jobWorkflowRef = payloadNode.path(JOB_WORKFLOW_REF_FIELD).asText(null);
        if (!properties.expectedJobWorkflowRef().equals(jobWorkflowRef)) {
            throw new InvalidTokenException("Invalid job_workflow_ref claim: expected "
                    + sanitize(properties.expectedJobWorkflowRef()) + BUT_GOT + sanitize(jobWorkflowRef));
        }

        validateOptionalHardeningClaims(payloadNode);
    }

    private void validateAudience(final JsonNode audNode) {
        final String expectedAud = properties.expectedAudience();
        if (audNode.isArray()) {
            boolean matched = false;
            for (final JsonNode item : audNode) {
                if (expectedAud.equals(item.asText())) {
                    matched = true;
                    break;
                }
            }
            if (!matched) {
                throw new InvalidTokenException("Invalid token audience array, missing: " + sanitize(expectedAud));
            }
        } else if (audNode.isTextual()) {
            if (!expectedAud.equals(audNode.asText())) {
                throw new InvalidTokenException(
                        "Invalid token audience: expected "
                                + sanitize(expectedAud) + BUT_GOT + sanitize(audNode.asText()));
            }
        } else {
            throw new InvalidTokenException("Missing or invalid 'aud' claim");
        }
    }

    private void validateOptionalHardeningClaims(final JsonNode payloadNode) {
        if (properties.expectedEventName() != null
                && !properties.expectedEventName().equals(payloadNode.path(EVENT_NAME_FIELD).asText(null))) {
            throw new InvalidTokenException("Invalid event_name claim: expected "
                    + sanitize(properties.expectedEventName()));
        }
        if (properties.expectedRunnerEnvironment() != null
                && !properties.expectedRunnerEnvironment()
                .equals(payloadNode.path(RUNNER_ENVIRONMENT_FIELD).asText(null))) {
            throw new InvalidTokenException("Invalid runner_environment claim: expected "
                    + sanitize(properties.expectedRunnerEnvironment()));
        }
    }

    private Instant parseIssuedAt(final JsonNode payloadNode) {
        if (payloadNode.has(IAT_FIELD) && payloadNode.get(IAT_FIELD).isNumber()
                && payloadNode.get(IAT_FIELD).canConvertToLong()) {
            return toInstantSafe(payloadNode.get(IAT_FIELD).asLong());
        }
        return null;
    }

    private OidcToken buildOidcToken(final JsonNode payloadNode) {
        final String subject = payloadNode.path(SUB_FIELD).asText("");
        final String repository = payloadNode.path(REPOSITORY_FIELD).asText("");
        final String ref = payloadNode.path(REF_FIELD).asText("");
        final String jobWorkflowRef = payloadNode.path(JOB_WORKFLOW_REF_FIELD).asText("");
        final String runId = payloadNode.path(RUN_ID_FIELD).asText(null);
        final String runAttempt = payloadNode.path(RUN_ATTEMPT_FIELD).asText(null);
        final String actor = payloadNode.path(ACTOR_FIELD).asText(null);

        final Instant expiresAt = toInstantSafe(payloadNode.path(EXP_FIELD).asLong());
        final Instant issuedAt = parseIssuedAt(payloadNode);

        final Map<String, Object> rawClaims = objectMapper.convertValue(
                payloadNode, new TypeReference<>() { });

        return new OidcToken(
                subject,
                repository,
                ref,
                jobWorkflowRef,
                runId,
                runAttempt,
                actor,
                expiresAt,
                issuedAt,
                rawClaims
        );
    }

    private static String sanitize(final String input) {
        if (input == null) {
            return "null";
        }
        final String truncated = input.length() > MAX_SANITIZED_LENGTH
                ? input.substring(0, MAX_SANITIZED_LENGTH) + "..."
                : input;
        return truncated.replaceAll(
                "[\\r\\n\\t\\u0000-\\u001f\\u007f-\\u009f\\u2028\\u2029\\u202a-\\u202e\\u2066-\\u2069]",
                "_");
    }
}
