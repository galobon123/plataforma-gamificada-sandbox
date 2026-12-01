package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OidcTokenValidatorTest {

    private static final String KID = "test-kid-1";
    private static final String ISSUER = "https://token.actions.githubusercontent.com";
    private static final String AUDIENCE = "sandbox-grader";
    private static final String REPOSITORY = "utn-tpi-p4/tpi-sandbox-tests";
    private static final String REPOSITORY_ID = "88888888";
    private static final String REPOSITORY_OWNER_ID = "99999999";
    private static final String REF = "refs/heads/main";
    private static final String WORKFLOW_REF = "utn-tpi-p4/tpi-sandbox-tests/.github/workflows/grade.yml@refs/heads/main";
    private static final long SKEW_SECONDS = 30L;
    private static final BigInteger BIG_INTEGER_OVERFLOW = new BigInteger("18446744073709551616"); // 2^64

    private KeyPair keyPair;
    private KeyPair otherKeyPair;
    private Map<String, PublicKey> keyStore;
    private JwksKeyProvider keyProvider;
    private OidcProperties properties;
    private ObjectMapper objectMapper;
    private MutableClock clock;
    private OidcTokenValidator validator;

    @BeforeEach
    void setUp() throws NoSuchAlgorithmException {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keyPair = generator.generateKeyPair();
        otherKeyPair = generator.generateKeyPair();

        keyStore = new HashMap<>();
        keyStore.put(KID, keyPair.getPublic());
        keyProvider = kid -> {
            final PublicKey key = keyStore.get(kid);
            if (key == null) {
                throw new UnknownKeyIdException("Unknown key ID: " + kid);
            }
            return key;
        };

        properties = new OidcProperties(
                ISSUER,
                AUDIENCE,
                REPOSITORY,
                REF,
                WORKFLOW_REF,
                SKEW_SECONDS,
                REPOSITORY_ID,
                REPOSITORY_OWNER_ID,
                null,
                null
        );

        objectMapper = new ObjectMapper();
        clock = new MutableClock(Instant.parse("2026-10-06T15:00:00Z"));
        validator = new OidcTokenValidator(keyProvider, properties, objectMapper, clock);
    }

    @Test
    @DisplayName("Valida exitosamente un token JWT con todos los claims requeridos")
    void validatesValidToken() {
        final Map<String, Object> claims = defaultClaims();
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        final OidcToken token = validator.validate(jwt);

        assertThat(token).isNotNull();
        assertThat(token.subject()).isEqualTo("repo:utn-tpi-p4/tpi-sandbox-tests:ref:refs/heads/main");
        assertThat(token.repository()).isEqualTo(REPOSITORY);
        assertThat(token.ref()).isEqualTo(REF);
        assertThat(token.jobWorkflowRef()).isEqualTo(WORKFLOW_REF);
        assertThat(token.runId()).isEqualTo("12345678");
        assertThat(token.runAttempt()).isEqualTo("1");
        assertThat(token.actor()).isEqualTo("octocat");
        assertThat(token.expiresAt()).isEqualTo(Instant.ofEpochSecond((long) claims.get("exp")));
        assertThat(token.issuedAt()).isEqualTo(Instant.ofEpochSecond((long) claims.get("iat")));
    }

    @Test
    @DisplayName("Acepta tokens precedidos por el prefijo 'Bearer '")
    void acceptsBearerPrefixedToken() {
        final String jwt = buildSignedJwt("RS256", KID, defaultClaims(), keyPair.getPrivate());
        final OidcToken token = validator.validate("Bearer " + jwt);

        assertThat(token).isNotNull();
        assertThat(token.repository()).isEqualTo(REPOSITORY);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t", "\n"})
    @DisplayName("Rechaza tokens nulos o vacíos")
    void rejectsBlankToken(final String blank) {
        assertThatThrownBy(() -> validator.validate(blank))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Token must not be null or blank");
    }

    @Test
    @DisplayName("Rechaza tokens con formato incorrecto (distinto de 3 partes)")
    void rejectsMalformedTokenParts() {
        assertThatThrownBy(() -> validator.validate("header.payload"))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("JWT must have 3 parts");

        assertThatThrownBy(() -> validator.validate("header.payload.signature.extra"))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("JWT must have 3 parts");
    }

    @Test
    @DisplayName("Rechaza algoritmo 'none'")
    void rejectsAlgorithmNone() {
        final String jwt = buildSignedJwt("none", KID, defaultClaims(), keyPair.getPrivate());
        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Unsupported algorithm");
    }

    @Test
    @DisplayName("Rechaza algoritmo simétrico HS256")
    void rejectsAlgorithmHs256() {
        final String jwt = buildSignedJwt("HS256", KID, defaultClaims(), keyPair.getPrivate());
        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Unsupported algorithm");
    }

    @Test
    @DisplayName("Rechaza algoritmo en minúsculas 'rs256' por distinción estricta de mayúsculas")
    void rejectsLowercaseAlgorithm() {
        final String jwt = buildSignedJwt("rs256", KID, defaultClaims(), keyPair.getPrivate());
        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Unsupported algorithm: rs256, expected RS256");
    }

    @Test
    @DisplayName("Rechaza token cuando el header no es un objeto JSON (por ejemplo un array)")
    void rejectsNonObjectHeader() {
        final String headerBase64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("[\"RS256\"]".getBytes(StandardCharsets.UTF_8));
        final String payloadBase64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{}".getBytes(StandardCharsets.UTF_8));
        final String rawToken = headerBase64 + "." + payloadBase64 + ".dummySig";

        assertThatThrownBy(() -> validator.validate(rawToken))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("JWT header must be a JSON object");
    }

    @Test
    @DisplayName("Rechaza token cuando el payload no es un objeto JSON (por ejemplo un array)")
    void rejectsNonObjectPayload() throws Exception {
        final String headerJson = "{\"alg\":\"RS256\",\"kid\":\"" + KID + "\"}";
        final String headerBase64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(headerJson.getBytes(StandardCharsets.UTF_8));
        final String payloadBase64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("[\"not\", \"an\", \"object\"]".getBytes(StandardCharsets.UTF_8));

        final Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(keyPair.getPrivate());
        signature.update((headerBase64 + "." + payloadBase64).getBytes(StandardCharsets.UTF_8));
        final String sigBase64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(signature.sign());

        final String rawToken = headerBase64 + "." + payloadBase64 + "." + sigBase64;

        assertThatThrownBy(() -> validator.validate(rawToken))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("JWT payload must be a JSON object");
    }

    @Test
    @DisplayName("Rechaza token sin encabezado kid")
    void rejectsMissingKid() {
        final String jwt = buildSignedJwt("RS256", null, defaultClaims(), keyPair.getPrivate());
        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Missing or blank 'kid'");
    }

    @Test
    @DisplayName("Propaga UnknownKeyIdException cuando el kid no existe")
    void propagatesUnknownKid() {
        final String jwt = buildSignedJwt("RS256", "non-existent-kid", defaultClaims(), keyPair.getPrivate());
        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(UnknownKeyIdException.class);
    }

    @Test
    @DisplayName("Rechaza token firmado con clave privada incorrecta")
    void rejectsInvalidSignature() {
        final String jwt = buildSignedJwt("RS256", KID, defaultClaims(), otherKeyPair.getPrivate());
        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("signature verification failed");
    }

    @Test
    @DisplayName("HU-5.3-T5: Rechaza token con exp vencido fuera del margen de clock skew")
    void rejectsExpiredToken() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("exp", clock.instant().minusSeconds(100).getEpochSecond());
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(TokenExpiredException.class)
                .hasMessageContaining("Token expired");
    }

    @Test
    @DisplayName("HU-5.3-T5: Acepta token expirado dentro del margen permitido de clock skew")
    void acceptsTokenWithinClockSkewTolerance() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("exp", clock.instant().minusSeconds(10).getEpochSecond());
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        final OidcToken token = validator.validate(jwt);
        assertThat(token).isNotNull();
    }

    @Test
    @DisplayName("HU-5.3-T5: El avance temporal del reloj invalida un token previamente aceptado")
    void timeAdvanceInvalidatesToken() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("iat", clock.instant().getEpochSecond());
        claims.put("exp", clock.instant().plusSeconds(300).getEpochSecond());
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        // A t=0: es válido
        assertThat(validator.validate(jwt)).isNotNull();

        // Avanzar el reloj 350 segundos (más allá de los 300s + 30s de skew)
        clock.advance(Duration.ofSeconds(350));

        // A t=350: el mismo token es rechazado
        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(TokenExpiredException.class);
    }

    @Test
    @DisplayName("Rechaza token con exp faltante o no numérico")
    void rejectsMissingOrNonNumericExp() {
        final Map<String, Object> claims = defaultClaims();
        claims.remove("exp");
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Missing or invalid 'exp' claim");

        claims.put("exp", "not-a-number");
        final String jwtStringExp = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());
        assertThatThrownBy(() -> validator.validate(jwtStringExp))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Missing or invalid 'exp' claim");
    }

    @Test
    @DisplayName("Rechaza token con valor exp enorme (overflow) envolviéndolo en InvalidTokenException")
    void rejectsOverflowExpTimestamp() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("exp", Long.MAX_VALUE);
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid timestamp value in token claims");
    }

    @Test
    @DisplayName("Rechaza token con exp fuera del rango de 64 bits (BigInteger > Long.MAX_VALUE)")
    void rejectsBigIntegerExpOutOfLongRange() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("exp", BIG_INTEGER_OVERFLOW);
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Missing or invalid 'exp' claim");
    }

    @Test
    @DisplayName("Rechaza token con nbf no numérico (ej. string)")
    void rejectsNonNumericNbf() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("nbf", "2026-10-06T15:00:00Z");
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid 'nbf' claim: must be a numeric timestamp");
    }

    @Test
    @DisplayName("Rechaza token con nbf fuera del rango de 64 bits (BigInteger > Long.MAX_VALUE)")
    void rejectsBigIntegerNbfOutOfLongRange() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("nbf", BIG_INTEGER_OVERFLOW);
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid 'nbf' claim: must be a numeric timestamp");
    }

    @Test
    @DisplayName("Rechaza token con iat no numérico (ej. string)")
    void rejectsNonNumericIat() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("iat", "invalid-iat-string");
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid 'iat' claim: must be a numeric timestamp");
    }

    @Test
    @DisplayName("Rechaza token con iat fuera del rango de 64 bits (BigInteger > Long.MAX_VALUE)")
    void rejectsBigIntegerIatOutOfLongRange() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("iat", BIG_INTEGER_OVERFLOW);
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid 'iat' claim: must be a numeric timestamp");
    }

    @Test
    @DisplayName("Acepta token con iat completamente ausente retornando issuedAt nulo")
    void acceptsMissingIat() {
        final Map<String, Object> claims = defaultClaims();
        claims.remove("iat");
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        final OidcToken token = validator.validate(jwt);
        assertThat(token).isNotNull();
        assertThat(token.issuedAt()).isNull();
    }

    @Test
    @DisplayName("Rechaza token con iat explícito nulo (iat: null) exigiendo timestamp numérico")
    void rejectsExplicitNullIat() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("iat", null);
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid 'iat' claim: must be a numeric timestamp");
    }

    @Test
    @DisplayName("Rechaza token con nbf en el futuro fuera del clock skew")
    void rejectsFutureNbf() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("nbf", clock.instant().plusSeconds(60).getEpochSecond());
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Token is not yet valid");
    }

    @Test
    @DisplayName("Rechaza token con iat en el futuro fuera del clock skew")
    void rejectsFutureIat() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("iat", clock.instant().plusSeconds(60).getEpochSecond());
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Token issued in the future");
    }

    @Test
    @DisplayName("HU-5.3-T3: Rechaza token con issuer disconforme")
    void rejectsInvalidIssuer() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("iss", "https://untrusted-issuer.com");
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid token issuer");
    }

    @Test
    @DisplayName("HU-5.3-T3: Rechaza token con audience disconforme")
    void rejectsInvalidAudience() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("aud", "wrong-audience");
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid token audience");
    }

    @Test
    @DisplayName("HU-5.3-T3: Acepta audience como array que contiene el expectedAudience")
    void acceptsAudienceArray() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("aud", List.of("other-service", AUDIENCE));
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        final OidcToken token = validator.validate(jwt);
        assertThat(token).isNotNull();
    }

    @Test
    @DisplayName("HU-5.3-T3: Rechaza token de otro repositorio")
    void rejectsInvalidRepository() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("repository", "other-org/other-repo");
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid repository claim");
    }

    @Test
    @DisplayName("HU-5.3-T3: Rechaza token con repository_id ausente o disconforme")
    void rejectsInvalidRepositoryId() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("repository_id", "wrong-repo-id");
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid repository_id claim");

        claims.remove("repository_id");
        final String missingIdJwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());
        assertThatThrownBy(() -> validator.validate(missingIdJwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid repository_id claim");
    }

    @Test
    @DisplayName("HU-5.3-T3: Rechaza token con repository_owner_id ausente o disconforme")
    void rejectsInvalidRepositoryOwnerId() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("repository_owner_id", "wrong-owner-id");
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid repository_owner_id claim");

        claims.remove("repository_owner_id");
        final String missingOwnerIdJwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());
        assertThatThrownBy(() -> validator.validate(missingOwnerIdJwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid repository_owner_id claim");
    }

    @Test
    @DisplayName("HU-5.3-T3: Rechaza token de otra rama (ref)")
    void rejectsInvalidRef() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("ref", "refs/heads/feature-branch");
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid ref claim");
    }

    @Test
    @DisplayName("HU-5.3-T3: Rechaza token de otro job_workflow_ref")
    void rejectsInvalidJobWorkflowRef() {
        final Map<String, Object> claims = defaultClaims();
        claims.put("job_workflow_ref", "utn-tpi-p4/tpi-sandbox-tests/.github/workflows/other.yml@refs/heads/main");
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid job_workflow_ref claim");
    }

    @Test
    @DisplayName("Sanitiza y trunca mensajes de error con claims largos, saltos de línea, separadores y BiDi")
    void sanitizesUntrustedClaimInExceptions() {
        final Map<String, Object> claims = defaultClaims();
        final String maliciousRepo = "bad\r\n\u2028\u2029repo\u202Ereversed" + "A".repeat(100);
        claims.put("repository", maliciousRepo);
        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());

        assertThatThrownBy(() -> validator.validate(jwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageNotContaining("\r")
                .hasMessageNotContaining("\n")
                .hasMessageNotContaining("\u2028")
                .hasMessageNotContaining("\u2029")
                .hasMessageNotContaining("\u202E")
                .hasMessageContaining("bad____repo_reversed");
    }

    @Test
    @DisplayName("HU-5.3-T3: Valida claims opcionales de endurecimiento si están configurados")
    void validatesConfiguredHardeningClaims() {
        final OidcProperties hardenedProps = new OidcProperties(
                ISSUER,
                AUDIENCE,
                REPOSITORY,
                REF,
                WORKFLOW_REF,
                SKEW_SECONDS,
                REPOSITORY_ID,
                REPOSITORY_OWNER_ID,
                "workflow_dispatch",
                "github-hosted"
        );
        final OidcTokenValidator hardenedValidator = new OidcTokenValidator(
                keyProvider, hardenedProps, objectMapper, clock);

        final Map<String, Object> claims = defaultClaims();
        claims.put("event_name", "workflow_dispatch");
        claims.put("runner_environment", "github-hosted");

        final String jwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());
        assertThat(hardenedValidator.validate(jwt)).isNotNull();

        // Si event_name no coincide -> rechaza
        claims.put("event_name", "push");
        final String badJwt = buildSignedJwt("RS256", KID, claims, keyPair.getPrivate());
        assertThatThrownBy(() -> hardenedValidator.validate(badJwt))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid event_name claim");
    }

    private Map<String, Object> defaultClaims() {
        final Map<String, Object> claims = new HashMap<>();
        claims.put("iss", ISSUER);
        claims.put("aud", AUDIENCE);
        claims.put("repository", REPOSITORY);
        claims.put("repository_id", REPOSITORY_ID);
        claims.put("repository_owner_id", REPOSITORY_OWNER_ID);
        claims.put("ref", REF);
        claims.put("job_workflow_ref", WORKFLOW_REF);
        claims.put("sub", "repo:utn-tpi-p4/tpi-sandbox-tests:ref:refs/heads/main");
        claims.put("run_id", "12345678");
        claims.put("run_attempt", "1");
        claims.put("actor", "octocat");
        claims.put("iat", clock.instant().getEpochSecond());
        claims.put("exp", clock.instant().plusSeconds(300).getEpochSecond());
        return claims;
    }

    private String buildSignedJwt(final String alg, final String kid,
            final Map<String, Object> claims, final PrivateKey signingKey) {
        try {
            final Map<String, Object> header = new HashMap<>();
            header.put("alg", alg);
            header.put("typ", "JWT");
            if (kid != null) {
                header.put("kid", kid);
            }

            final String headerJson = objectMapper.writeValueAsString(header);
            final String payloadJson = objectMapper.writeValueAsString(claims);

            final String headerBase64 = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(headerJson.getBytes(StandardCharsets.UTF_8));
            final String payloadBase64 = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));

            final String signingInput = headerBase64 + "." + payloadBase64;

            final byte[] signatureBytes;
            if ("RS256".equals(alg)) {
                final Signature signature = Signature.getInstance("SHA256withRSA");
                signature.initSign(signingKey);
                signature.update(signingInput.getBytes(StandardCharsets.UTF_8));
                signatureBytes = signature.sign();
            } else {
                signatureBytes = "dummy-signature".getBytes(StandardCharsets.UTF_8);
            }

            final String signatureBase64 = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(signatureBytes);

            return signingInput + "." + signatureBase64;
        } catch (final Exception ex) {
            throw new RuntimeException("Failed to create test JWT", ex);
        }
    }

    private static final class MutableClock extends Clock {
        private Instant currentInstant;

        MutableClock(final Instant initial) {
            this.currentInstant = initial;
        }

        void advance(final Duration duration) {
            currentInstant = currentInstant.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return currentInstant;
        }
    }
}
