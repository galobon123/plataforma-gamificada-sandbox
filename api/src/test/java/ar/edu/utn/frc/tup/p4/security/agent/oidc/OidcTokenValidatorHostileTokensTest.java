package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tokens that are almost right: each case flips one thing a forger could try and the
 * validator must say no with its own exception, never accept and never fail with a
 * generic one (which would reach the client as a 500).
 */
class OidcTokenValidatorHostileTokensTest {

    private static final String KID = "kid-1";
    private static final String ISSUER = "https://token.actions.githubusercontent.com";
    private static final String AUDIENCE = "sandbox-grader";
    private static final String REPOSITORY = "utn-tpi-p4/tpi-sandbox-tests";
    private static final String REPOSITORY_ID = "88888888";
    private static final String OWNER_ID = "99999999";
    private static final String REF = "refs/heads/main";
    private static final String WORKFLOW_REF = REPOSITORY + "/.github/workflows/grade.yml@" + REF;
    private static final long SKEW = 30L;
    private static final Instant NOW = Instant.parse("2026-10-23T15:00:00Z");

    private final ObjectMapper mapper = new ObjectMapper();
    private KeyPair trusted;
    private KeyPair attacker;
    private PublicKey keyServed;
    private OidcTokenValidator validator;
    private OidcTokenValidator hardened;

    @BeforeEach
    void setUp() throws NoSuchAlgorithmException {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        trusted = generator.generateKeyPair();
        attacker = generator.generateKeyPair();
        keyServed = trusted.getPublic();
        final JwksKeyProvider keys = kid -> {
            if (!KID.equals(kid)) {
                throw new UnknownKeyIdException("Unknown key ID: " + kid);
            }
            return keyServed;
        };
        final Clock clock = new FixedClock();
        validator = new OidcTokenValidator(keys, properties(null, null), mapper, clock);
        hardened = new OidcTokenValidator(keys, properties("workflow_dispatch", "github-hosted"), mapper, clock);
    }

    // ---- audience -------------------------------------------------------------------------

    static Stream<Arguments> audiencesThatAreNotTheExpectedOne() {
        return Stream.of(
                Arguments.of("array without it", List.of("other-service", "sandbox-grader-evil")),
                Arguments.of("empty array", List.of()),
                Arguments.of("array of numbers", List.of(1, 2)),
                Arguments.of("nested array", List.of(List.of(AUDIENCE))),
                Arguments.of("a number", 42),
                Arguments.of("an object", Map.of("aud", AUDIENCE)),
                Arguments.of("a longer value", AUDIENCE + "-evil"),
                Arguments.of("another case", "Sandbox-Grader"),
                Arguments.of("a trailing slash", AUDIENCE + "/"),
                Arguments.of("a leading space", " " + AUDIENCE));
    }

    @ParameterizedTest(name = "audience: {0}")
    @MethodSource("audiencesThatAreNotTheExpectedOne")
    void rejectsAnAudienceThatIsNotExactlyTheExpectedOne(final String label, final Object audience) {
        final Map<String, Object> claims = claims();
        claims.put("aud", audience);

        assertThatThrownBy(() -> validator.validate(signed(claims)))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("aud");
    }

    @Test
    void rejectsATokenWithoutAudienceOrWithANullOne() {
        final Map<String, Object> missing = claims();
        missing.remove("aud");
        final Map<String, Object> explicitNull = claims();
        explicitNull.put("aud", null);

        assertThatThrownBy(() -> validator.validate(signed(missing))).isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("'aud'");
        assertThatThrownBy(() -> validator.validate(signed(explicitNull))).isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("'aud'");
    }

    @Test
    void acceptsTheExpectedAudienceAnywhereInAnArray() {
        final Map<String, Object> claims = claims();
        claims.put("aud", List.of("a", AUDIENCE, "b"));

        assertThat(validator.validate(signed(claims)).repository()).isEqualTo(REPOSITORY);
    }

    // ---- identity claims: near misses ------------------------------------------------------

    static Stream<Arguments> nearMissesOfAnIdentityClaim() {
        return Stream.of(
                Arguments.of("iss", ISSUER + "/", "issuer"),
                Arguments.of("iss", "https://token.actions.githubusercontent.com.evil.example", "issuer"),
                Arguments.of("repository", REPOSITORY.toUpperCase(), "repository"),
                Arguments.of("repository", REPOSITORY + "-fork", "repository"),
                Arguments.of("repository", " " + REPOSITORY, "repository"),
                Arguments.of("repository_id", REPOSITORY_ID + " ", "repository_id"),
                Arguments.of("repository_id", "088888888", "repository_id"),
                Arguments.of("repository_owner_id", "9999999", "repository_owner_id"),
                Arguments.of("repository_owner_id", "", "repository_owner_id"),
                Arguments.of("ref", "refs/heads/main2", "ref"),
                Arguments.of("ref", "refs/tags/main", "ref"),
                Arguments.of("ref", "refs/heads/Main", "ref"),
                Arguments.of("job_workflow_ref", WORKFLOW_REF.replace("@refs/heads/main", "@refs/heads/dev"),
                        "job_workflow_ref"),
                Arguments.of("job_workflow_ref", WORKFLOW_REF.replace("grade.yml", "other.yml"),
                        "job_workflow_ref"),
                Arguments.of("job_workflow_ref", "evil/repo/.github/workflows/grade.yml@" + REF, "job_workflow_ref"));
    }

    @ParameterizedTest(name = "{0} = {1}")
    @MethodSource("nearMissesOfAnIdentityClaim")
    void rejectsAnIdentityClaimThatOnlyAlmostMatches(final String claim, final String value, final String named) {
        final Map<String, Object> claims = claims();
        claims.put(claim, value);

        assertThatThrownBy(() -> validator.validate(signed(claims)))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining(named);
    }

    @ParameterizedTest
    @ValueSource(strings = {"iss", "repository", "repository_id", "repository_owner_id", "ref", "job_workflow_ref"})
    void rejectsATokenThatLacksAnIdentityClaim(final String claim) {
        final Map<String, Object> claims = claims();
        claims.remove(claim);

        assertThatThrownBy(() -> validator.validate(signed(claims)))
                .isInstanceOf(InvalidTokenException.class);
    }

    // ---- time ----------------------------------------------------------------------------

    @Test
    void expiryIsInclusiveOfTheSkewAndNotOneSecondMore() {
        final Map<String, Object> onTheEdge = claims();
        onTheEdge.put("exp", NOW.minusSeconds(SKEW).getEpochSecond());
        final Map<String, Object> pastTheEdge = claims();
        pastTheEdge.put("exp", NOW.minusSeconds(SKEW + 1).getEpochSecond());

        assertThat(validator.validate(signed(onTheEdge))).isNotNull();
        assertThatThrownBy(() -> validator.validate(signed(pastTheEdge))).isInstanceOf(TokenExpiredException.class);
    }

    @Test
    void notBeforeIsInclusiveOfTheSkewAndNotOneSecondMore() {
        final Map<String, Object> onTheEdge = claims();
        onTheEdge.put("nbf", NOW.plusSeconds(SKEW).getEpochSecond());
        final Map<String, Object> pastTheEdge = claims();
        pastTheEdge.put("nbf", NOW.plusSeconds(SKEW + 1).getEpochSecond());

        assertThat(validator.validate(signed(onTheEdge))).isNotNull();
        assertThatThrownBy(() -> validator.validate(signed(pastTheEdge)))
                .isInstanceOf(InvalidTokenException.class).hasMessageContaining("not yet valid");
    }

    @Test
    void issuedAtIsInclusiveOfTheSkewAndNotOneSecondMore() {
        final Map<String, Object> onTheEdge = claims();
        onTheEdge.put("iat", NOW.plusSeconds(SKEW).getEpochSecond());
        final Map<String, Object> pastTheEdge = claims();
        pastTheEdge.put("iat", NOW.plusSeconds(SKEW + 1).getEpochSecond());

        assertThat(validator.validate(signed(onTheEdge))).isNotNull();
        assertThatThrownBy(() -> validator.validate(signed(pastTheEdge)))
                .isInstanceOf(InvalidTokenException.class).hasMessageContaining("issued in the future");
    }

    @Test
    void anExpiredTokenIsNotSavedByAValidNotBefore() {
        final Map<String, Object> claims = claims();
        claims.put("exp", NOW.minusSeconds(3600).getEpochSecond());
        claims.put("nbf", NOW.minusSeconds(7200).getEpochSecond());

        assertThatThrownBy(() -> validator.validate(signed(claims))).isInstanceOf(TokenExpiredException.class);
    }

    // ---- header --------------------------------------------------------------------------

    static Stream<Arguments> algorithmsThatAreNotRs256() {
        return Stream.of(
                Arguments.of("a number", 256),
                Arguments.of("an array", List.of("RS256")),
                Arguments.of("an object", Map.of("alg", "RS256")),
                Arguments.of("a trailing space", "RS256 "),
                Arguments.of("RS384", "RS384"),
                Arguments.of("PS256", "PS256"),
                Arguments.of("ES256", "ES256"),
                Arguments.of("null", null),
                Arguments.of("empty", ""));
    }

    @ParameterizedTest(name = "alg: {0}")
    @MethodSource("algorithmsThatAreNotRs256")
    void rejectsAnyAlgorithmButRs256EvenWithAValidSignature(final String label, final Object alg) {
        final Map<String, Object> header = header();
        header.put("alg", alg);

        assertThatThrownBy(() -> validator.validate(sign(header, claims(), trusted.getPrivate())))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Unsupported algorithm");
    }

    @Test
    void rejectsATokenWithoutAlgorithm() {
        final Map<String, Object> header = header();
        header.remove("alg");

        assertThatThrownBy(() -> validator.validate(sign(header, claims(), trusted.getPrivate())))
                .isInstanceOf(InvalidTokenException.class).hasMessageContaining("Unsupported algorithm");
    }

    static Stream<Arguments> kidsThatAreNotAUsableString() {
        return Stream.of(
                Arguments.of("empty", ""),
                Arguments.of("blank", "   "),
                Arguments.of("an array", List.of(KID)),
                Arguments.of("an object", Map.of("kid", KID)),
                Arguments.of("null", null));
    }

    @ParameterizedTest(name = "kid: {0}")
    @MethodSource("kidsThatAreNotAUsableString")
    void rejectsAKidThatIsNotAUsableString(final String label, final Object kid) {
        final Map<String, Object> header = header();
        header.put("kid", kid);

        assertThatThrownBy(() -> validator.validate(sign(header, claims(), trusted.getPrivate())))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("'kid'");
    }

    @Test
    void aKeyEmbeddedInTheHeaderIsNeverTrusted() {
        final Map<String, Object> header = header();
        header.put("jwk", Map.of("kty", "RSA", "n", Base64.getUrlEncoder().withoutPadding()
                .encodeToString(((java.security.interfaces.RSAPublicKey) attacker.getPublic())
                        .getModulus().toByteArray()), "e", "AQAB"));
        header.put("jku", "https://evil.example/jwks.json");
        header.put("x5u", "https://evil.example/cert.pem");

        assertThatThrownBy(() -> validator.validate(sign(header, claims(), attacker.getPrivate())))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("signature verification failed");
    }

    @Test
    void aKidOfTheAttackersChoiceDoesNotReachTheTrustedKeys() {
        final Map<String, Object> header = header();
        header.put("kid", "attacker-key");

        assertThatThrownBy(() -> validator.validate(sign(header, claims(), attacker.getPrivate())))
                .isInstanceOf(UnknownKeyIdException.class);
    }

    // ---- signature -----------------------------------------------------------------------

    @Test
    void aTokenWhosePayloadWasEditedAfterSigningIsRejected() {
        final String[] parts = signed(claims()).split("\\.");
        final Map<String, Object> forged = claims();
        forged.put("repository_id", "1");
        final String forgedPayload = b64(json(forged));

        assertThatThrownBy(() -> validator.validate(parts[0] + "." + forgedPayload + "." + parts[2]))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("signature verification failed");
    }

    @Test
    void aTokenWhoseHeaderWasEditedAfterSigningIsRejected() {
        final String[] parts = signed(claims()).split("\\.");
        final Map<String, Object> other = header();
        other.put("typ", "at+jwt");

        assertThatThrownBy(() -> validator.validate(b64(json(other)) + "." + parts[1] + "." + parts[2]))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("signature verification failed");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "!!!", "AAAA", "a+b/c=", "x"})
    void rejectsASignatureThatIsEmptyShortOrNotBase64Url(final String signature) {
        final String[] parts = signed(claims()).split("\\.");

        assertThatThrownBy(() -> validator.validate(parts[0] + "." + parts[1] + "." + signature))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("signature verification failed");
    }

    @Test
    void aTruncatedSignatureIsRejected() {
        final String[] parts = signed(claims()).split("\\.");

        assertThatThrownBy(() -> validator.validate(
                parts[0] + "." + parts[1] + "." + parts[2].substring(0, parts[2].length() / 2)))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void aProviderThatServesAnEcKeyForTheKidIsAnInvalidTokenNotAServerError() throws Exception {
        final KeyPairGenerator ec = KeyPairGenerator.getInstance("EC");
        ec.initialize(256);
        keyServed = ec.generateKeyPair().getPublic();

        assertThatThrownBy(() -> validator.validate(signed(claims())))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("signature verification failed");
    }

    @Test
    void aProviderThatServesNoKeyIsAnInvalidTokenNotAServerError() {
        keyServed = null;

        assertThatThrownBy(() -> validator.validate(signed(claims())))
                .isInstanceOf(InvalidTokenException.class);
    }

    // ---- structure ------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"@@@", "a b", "e30=", "e30==="})
    void rejectsAHeaderThatIsNotBase64UrlJson(final String header) {
        assertThatThrownBy(() -> validator.validate(header + "." + b64("{}") + "." + b64("sig")))
                .isInstanceOf(InvalidTokenException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"not json", "{\"a\":", "[1]", "\"text\"", "123", "null", ""})
    void rejectsAPayloadThatIsNotAJsonObject(final String payload) {
        final Map<String, Object> header = header();
        final String headerPart = b64(json(header));
        final String payloadPart = b64(payload);
        final String signingInput = headerPart + "." + payloadPart;

        assertThatThrownBy(() -> validator.validate(signingInput + "." + b64(rs256(signingInput,
                trusted.getPrivate()))))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void acceptsTheBearerPrefixInAnyCaseAndRejectsADoubledOne() {
        final String jwt = signed(claims());

        assertThat(validator.validate("bearer " + jwt)).isNotNull();
        assertThat(validator.validate("BEARER   " + jwt + "  ")).isNotNull();
        assertThatThrownBy(() -> validator.validate("Bearer Bearer " + jwt))
                .isInstanceOf(InvalidTokenException.class);
    }

    // ---- optional hardening claims -------------------------------------------------------

    @Test
    void whenConfigured_aWrongRunnerEnvironmentIsRejected() {
        final Map<String, Object> claims = claims();
        claims.put("event_name", "workflow_dispatch");
        claims.put("runner_environment", "self-hosted");

        assertThatThrownBy(() -> hardened.validate(signed(claims)))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("runner_environment");
    }

    @ParameterizedTest
    @ValueSource(strings = {"event_name", "runner_environment"})
    void whenConfigured_aMissingHardeningClaimIsRejected(final String missing) {
        final Map<String, Object> claims = claims();
        claims.put("event_name", "workflow_dispatch");
        claims.put("runner_environment", "github-hosted");
        claims.remove(missing);

        assertThatThrownBy(() -> hardened.validate(signed(claims)))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining(missing);
    }

    @Test
    void whenNotConfigured_theHardeningClaimsAreNotRequired() {
        assertThat(validator.validate(signed(claims()))).isNotNull();
    }

    // ---- helpers ---------------------------------------------------------------------------

    private static OidcProperties properties(final String eventName, final String runnerEnvironment) {
        return new OidcProperties(ISSUER, AUDIENCE, REPOSITORY, REF, WORKFLOW_REF, SKEW, REPOSITORY_ID, OWNER_ID,
                eventName, runnerEnvironment);
    }

    private Map<String, Object> header() {
        final Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        header.put("typ", "JWT");
        header.put("kid", KID);
        return header;
    }

    private Map<String, Object> claims() {
        final Map<String, Object> claims = new HashMap<>();
        claims.put("iss", ISSUER);
        claims.put("aud", AUDIENCE);
        claims.put("repository", REPOSITORY);
        claims.put("repository_id", REPOSITORY_ID);
        claims.put("repository_owner_id", OWNER_ID);
        claims.put("ref", REF);
        claims.put("job_workflow_ref", WORKFLOW_REF);
        claims.put("sub", "repo:" + REPOSITORY + ":ref:" + REF);
        claims.put("iat", NOW.getEpochSecond());
        claims.put("exp", NOW.plusSeconds(300).getEpochSecond());
        return claims;
    }

    private String signed(final Map<String, Object> claims) {
        return sign(header(), claims, trusted.getPrivate());
    }

    private String sign(final Map<String, Object> header, final Map<String, Object> claims, final PrivateKey key) {
        final String signingInput = b64(json(header)) + "." + b64(json(claims));
        return signingInput + "." + b64(rs256(signingInput, key));
    }

    private String json(final Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (final com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static byte[] rs256(final String signingInput, final PrivateKey key) {
        try {
            final Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(key);
            signature.update(signingInput.getBytes(StandardCharsets.UTF_8));
            return signature.sign();
        } catch (final java.security.GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String b64(final String text) {
        return b64(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String b64(final byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static final class FixedClock extends Clock {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return NOW;
        }
    }
}
