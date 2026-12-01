package ar.edu.utn.frc.tup.p4.security.agent;

import ar.edu.utn.frc.tup.p4.security.agent.oidc.JwksKeyProvider;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.UnknownKeyIdException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * El camino real de punta a punta: un JWT RS256 firmado con una clave local
 * atraviesa el filtro, el {@code OidcAgentAuthenticator} y el
 * {@code OidcTokenValidator} reales (con las propiedades {@code expected-*} de
 * la aplicacion); solo se reemplaza el proveedor de claves para no salir a GitHub.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(RealOidcAuthenticationIntegrationTest.KeysConfig.class)
class RealOidcAuthenticationIntegrationTest {

    private static final String ROUTE = "/api/sandbox/public/grading-jobs/real-probe";
    private static final String KID = "test-kid";
    private static final KeyPair TRUSTED_KEY = newKeyPair();
    private static final KeyPair OTHER_KEY = newKeyPair();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @LocalServerPort
    private int port;

    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    @DisplayName("Un JWT valido llega a la ruta con run_id y run_attempt de la corrida")
    void validJwtExposesTheRunIdentity() throws Exception {
        final HttpResponse<String> response = get(bearer(claims(), TRUSTED_KEY.getPrivate(), KID));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("998877:2");
    }

    @Test
    @DisplayName("Un JWT firmado con otra clave responde 401 SANDBOX_INVALID_TOKEN")
    void jwtSignedWithAnotherKeyIsRejected() throws Exception {
        final HttpResponse<String> response = get(bearer(claims(), OTHER_KEY.getPrivate(), KID));

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("\"code\":\"SANDBOX_INVALID_TOKEN\"");
    }

    @Test
    @DisplayName("Un JWT de otro repositorio responde 401 SANDBOX_INVALID_TOKEN")
    void jwtFromAnotherRepositoryIsRejected() throws Exception {
        final Map<String, Object> claims = claims();
        claims.put("repository", "attacker/fork");

        final HttpResponse<String> response = get(bearer(claims, TRUSTED_KEY.getPrivate(), KID));

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("\"code\":\"SANDBOX_INVALID_TOKEN\"");
    }

    @Test
    @DisplayName("Un JWT vencido responde 401 SANDBOX_TOKEN_EXPIRED")
    void expiredJwtIsRejected() throws Exception {
        final Map<String, Object> claims = claims();
        claims.put("iat", Instant.now().minusSeconds(600).getEpochSecond());
        claims.put("exp", Instant.now().minusSeconds(300).getEpochSecond());

        final HttpResponse<String> response = get(bearer(claims, TRUSTED_KEY.getPrivate(), KID));

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("\"code\":\"SANDBOX_TOKEN_EXPIRED\"");
    }

    @Test
    @DisplayName("Un JWT con un kid desconocido responde 401 SANDBOX_UNKNOWN_KEY_ID")
    void unknownKidIsRejected() throws Exception {
        final HttpResponse<String> response = get(bearer(claims(), TRUSTED_KEY.getPrivate(), "other-kid"));

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("\"code\":\"SANDBOX_UNKNOWN_KEY_ID\"");
    }

    @Test
    @DisplayName("Un JWT sin run_attempt responde 401 SANDBOX_INVALID_TOKEN")
    void jwtWithoutRunAttemptIsRejected() throws Exception {
        final Map<String, Object> claims = claims();
        claims.remove("run_attempt");

        final HttpResponse<String> response = get(bearer(claims, TRUSTED_KEY.getPrivate(), KID));

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("\"code\":\"SANDBOX_INVALID_TOKEN\"");
    }

    @Test
    @DisplayName("Un JWT valido no autentica una ruta privada: sin headers del Gateway responde 401")
    void validJwtDoesNotAuthenticateAPrivateRoute() throws Exception {
        final HttpResponse<String> response =
                get("/api/sandbox/whoami", bearer(claims(), TRUSTED_KEY.getPrivate(), KID));

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("\"code\":\"UNAUTHENTICATED\"");
    }

    private HttpResponse<String> get(final String authorization) throws Exception {
        return get(ROUTE, authorization);
    }

    private HttpResponse<String> get(final String path, final String authorization) throws Exception {
        final HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Authorization", authorization)
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static Map<String, Object> claims() {
        final Map<String, Object> claims = new HashMap<>();
        claims.put("iss", "https://token.actions.githubusercontent.com");
        claims.put("aud", "sandbox-grader");
        claims.put("repository", "usuario-demo/tpi-grading-pipeline");
        claims.put("repository_id", "88888888");
        claims.put("repository_owner_id", "99999999");
        claims.put("ref", "refs/heads/main");
        claims.put("job_workflow_ref",
                "usuario-demo/tpi-grading-pipeline/.github/workflows/grade.yml@refs/heads/main");
        claims.put("sub", "repo:usuario-demo/tpi-grading-pipeline:ref:refs/heads/main");
        claims.put("run_id", "998877");
        claims.put("run_attempt", "2");
        claims.put("actor", "agent-ci");
        claims.put("event_name", "workflow_dispatch");
        claims.put("runner_environment", "github-hosted");
        claims.put("iat", Instant.now().getEpochSecond());
        claims.put("exp", Instant.now().plusSeconds(300).getEpochSecond());
        return claims;
    }

    private static String bearer(final Map<String, Object> claims, final PrivateKey key, final String kid) {
        try {
            final Map<String, Object> header = Map.of("alg", "RS256", "typ", "JWT", "kid", kid);
            final String signingInput = encode(MAPPER.writeValueAsBytes(header)) + "."
                    + encode(MAPPER.writeValueAsBytes(claims));
            final Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(key);
            signature.update(signingInput.getBytes(StandardCharsets.UTF_8));
            return "Bearer " + signingInput + "." + encode(signature.sign());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to generate test JWT", ex);
        }
    }

    private static String encode(final byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static KeyPair newKeyPair() {
        try {
            final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @TestConfiguration
    static class KeysConfig {

        @Bean
        @Primary
        JwksKeyProvider trustedKeys() {
            return kid -> {
                if (KID.equals(kid)) {
                    return TRUSTED_KEY.getPublic();
                }
                throw new UnknownKeyIdException("Unknown key ID: " + kid);
            };
        }

        @Bean
        RealProbeController realProbeController() {
            return new RealProbeController();
        }
    }

    @RestController
    static class RealProbeController {

        @GetMapping(ROUTE)
        String probe(@AuthenticationPrincipal final AgentIdentity identity) {
            return identity.runId() + ":" + identity.runAttempt();
        }
    }
}
