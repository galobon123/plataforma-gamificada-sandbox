package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import ar.edu.utn.frc.tup.p4.shared.errors.TestProblems;
import ar.edu.utn.frc.tup.p4.security.agent.AgentAuthenticationExceptionHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OidcValidationHttpMappingIntegrationTest {

    private static final String KID = "http-test-kid";
    private static final String ISSUER = "https://token.actions.githubusercontent.com";
    private static final String AUDIENCE = "sandbox-grader";
    private static final String REPOSITORY = "utn-tpi-p4/tpi-sandbox-tests";
    private static final String REPOSITORY_ID = "88888888";
    private static final String REPOSITORY_OWNER_ID = "99999999";
    private static final String REF = "refs/heads/main";
    private static final String WORKFLOW_REF = "utn-tpi-p4/tpi-sandbox-tests/.github/workflows/grade.yml@refs/heads/main";

    private KeyPair keyPair;
    private MutableClock clock;
    private ObjectMapper objectMapper;
    private OidcProperties properties;
    private OidcTokenValidator tokenValidator;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws NoSuchAlgorithmException {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keyPair = generator.generateKeyPair();

        clock = new MutableClock(Instant.parse("2026-10-06T12:00:00Z"));
        objectMapper = new ObjectMapper();
        properties = new OidcProperties(
                ISSUER,
                AUDIENCE,
                REPOSITORY,
                REF,
                WORKFLOW_REF,
                30L,
                REPOSITORY_ID,
                REPOSITORY_OWNER_ID,
                null,
                null
        );

        final JwksKeyProvider keyProvider = kid -> {
            if (KID.equals(kid)) {
                return keyPair.getPublic();
            }
            throw new UnknownKeyIdException("Unknown key ID: " + kid);
        };

        tokenValidator = new OidcTokenValidator(keyProvider, properties, objectMapper, clock);

        mockMvc = MockMvcBuilders
                .standaloneSetup(new AgentTestController(tokenValidator))
                .setControllerAdvice(new AgentAuthenticationExceptionHandler(TestProblems.factory()))
                .build();
    }

    @Test
    @DisplayName("Petición con token OIDC válido retorna HTTP 200 OK con datos del token")
    void validTokenReturnsOk() throws Exception {
        final String jwt = buildSignedJwt(defaultClaims(), keyPair.getPrivate());

        mockMvc.perform(get("/internal/grading-jobs/job-123/manifest")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.repository").value(REPOSITORY))
                .andExpect(jsonPath("$.runId").value("998877"));
    }

    @Test
    @DisplayName("HU-5.3-T5: Token vencido retorna HTTP 401 ProblemDetail con código SANDBOX_TOKEN_EXPIRED")
    void expiredTokenReturnsProblemDetail() throws Exception {
        final Map<String, Object> claims = defaultClaims();
        claims.put("exp", clock.instant().minusSeconds(100).getEpochSecond());
        final String jwt = buildSignedJwt(claims, keyPair.getPrivate());

        mockMvc.perform(get("/internal/grading-jobs/job-123/manifest")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("SANDBOX_TOKEN_EXPIRED"))
                .andExpect(jsonPath("$.detail").value("The authentication token has expired."))
                .andExpect(jsonPath("$.instance").value("/internal/grading-jobs/job-123/manifest"));
    }

    @Test
    @DisplayName("HU-5.3-T5: Flujo multi-llamada rechaza segunda llamada cuando el token expira con avance del reloj")
    void multiRequestFlowRejectsSecondCallWhenTokenExpires() throws Exception {
        final Map<String, Object> claims = defaultClaims();
        claims.put("iat", clock.instant().getEpochSecond());
        claims.put("exp", clock.instant().plusSeconds(300).getEpochSecond());
        final String jwt = buildSignedJwt(claims, keyPair.getPrivate());

        // Llamada 1 a t=0 (manifest) -> 200 OK
        mockMvc.perform(get("/internal/grading-jobs/job-123/manifest")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
                .andExpect(status().isOk());

        // Simular que el job tarda y el reloj avanza 350 segundos
        clock.advance(Duration.ofSeconds(350));

        // Llamada 2 a t=350 (source.tar) reutilizando el token inicial -> 401 SANDBOX_TOKEN_EXPIRED
        mockMvc.perform(get("/internal/grading-jobs/job-123/manifest")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SANDBOX_TOKEN_EXPIRED"));

        // Agente solicita token fresco T2 para la llamada a t=350 -> 200 OK
        final Map<String, Object> freshClaims = defaultClaims();
        freshClaims.put("iat", clock.instant().getEpochSecond());
        freshClaims.put("exp", clock.instant().plusSeconds(300).getEpochSecond());
        final String freshJwt = buildSignedJwt(freshClaims, keyPair.getPrivate());

        mockMvc.perform(get("/internal/grading-jobs/job-123/manifest")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + freshJwt))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("HU-5.3-T3: Token con repository_id no esperado retorna HTTP 401 SANDBOX_INVALID_TOKEN")
    void invalidRepositoryIdReturnsProblemDetail() throws Exception {
        final Map<String, Object> claims = defaultClaims();
        claims.put("repository_id", "wrong-id");
        final String jwt = buildSignedJwt(claims, keyPair.getPrivate());

        mockMvc.perform(get("/internal/grading-jobs/job-123/manifest")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("SANDBOX_INVALID_TOKEN"))
                .andExpect(jsonPath("$.detail").value("The authentication token is invalid or malformed."));
    }

    @Test
    @DisplayName("Token con timestamp desbordado (overflow) retorna HTTP 401 SANDBOX_INVALID_TOKEN en lugar de 500")
    void timestampOverflowReturnsInvalidToken401() throws Exception {
        final Map<String, Object> claims = defaultClaims();
        claims.put("exp", Long.MAX_VALUE);
        final String jwt = buildSignedJwt(claims, keyPair.getPrivate());

        mockMvc.perform(get("/internal/grading-jobs/job-123/manifest")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("SANDBOX_INVALID_TOKEN"))
                .andExpect(jsonPath("$.detail").value("The authentication token is invalid or malformed."));
    }

    @Test
    @DisplayName("HU-5.3-T3: Token de repositorio no esperado retorna HTTP 401 SANDBOX_INVALID_TOKEN")
    void invalidRepositoryReturnsProblemDetail() throws Exception {
        final Map<String, Object> claims = defaultClaims();
        claims.put("repository", "untrusted-org/untrusted-repo");
        final String jwt = buildSignedJwt(claims, keyPair.getPrivate());

        mockMvc.perform(get("/internal/grading-jobs/job-123/manifest")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("SANDBOX_INVALID_TOKEN"))
                .andExpect(jsonPath("$.detail").value("The authentication token is invalid or malformed."));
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
        claims.put("sub", "repo:" + REPOSITORY + ":ref:" + REF);
        claims.put("run_id", "998877");
        claims.put("run_attempt", "1");
        claims.put("actor", "agent-ci");
        claims.put("iat", clock.instant().getEpochSecond());
        claims.put("exp", clock.instant().plusSeconds(300).getEpochSecond());
        return claims;
    }

    private String buildSignedJwt(final Map<String, Object> claims, final PrivateKey signingKey) {
        try {
            final Map<String, Object> header = new HashMap<>();
            header.put("alg", "RS256");
            header.put("typ", "JWT");
            header.put("kid", KID);

            final String headerJson = objectMapper.writeValueAsString(header);
            final String payloadJson = objectMapper.writeValueAsString(claims);

            final String headerBase64 = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(headerJson.getBytes(StandardCharsets.UTF_8));
            final String payloadBase64 = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));

            final String signingInput = headerBase64 + "." + payloadBase64;

            final Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(signingKey);
            signature.update(signingInput.getBytes(StandardCharsets.UTF_8));
            final byte[] signatureBytes = signature.sign();

            final String signatureBase64 = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(signatureBytes);

            return signingInput + "." + signatureBase64;
        } catch (final Exception ex) {
            throw new RuntimeException("Failed to generate test JWT", ex);
        }
    }

    @RestController
    static final class AgentTestController {
        private final OidcTokenValidator validator;

        AgentTestController(final OidcTokenValidator targetValidator) {
            this.validator = targetValidator;
        }

        @GetMapping("/internal/grading-jobs/{jobId}/manifest")
        Map<String, String> getManifest(@RequestHeader(HttpHeaders.AUTHORIZATION) final String authHeader) {
            final OidcToken token = validator.validate(authHeader);
            return Map.of(
                    "repository", token.repository(),
                    "runId", token.runId()
            );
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
