package ar.edu.utn.frc.tup.p4.security.agent;

import ar.edu.utn.frc.tup.p4.security.agent.oidc.InvalidTokenException;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.JwksUnavailableException;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.TokenExpiredException;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La cadena de seguridad completa con un autenticador de prueba: las rutas del
 * agente exigen un token valido, los errores del token se responden como
 * problem+json y el ping publico no se ve afectado por un Bearer ajeno.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(AgentAuthenticationIntegrationTest.StubConfig.class)
class AgentAuthenticationIntegrationTest {

    private static final String AGENT_ROUTE = "/api/sandbox/public/grading-jobs/probe";

    @LocalServerPort
    private int port;

    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    @DisplayName("Sin Authorization la ruta del agente responde 401")
    void missingAuthorizationIsUnauthorized() throws Exception {
        assertThat(get(AGENT_ROUTE, null).statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("Con un token valido la ruta ve la identidad de la corrida")
    void validTokenExposesTheRunIdentity() throws Exception {
        final HttpResponse<String> response = get(AGENT_ROUTE, "Bearer ok");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("999:3");
    }

    @Test
    @DisplayName("Un token invalido responde 401 problem+json con el codigo estable")
    void invalidTokenIsUnauthorizedProblem() throws Exception {
        final HttpResponse<String> response = get(AGENT_ROUTE, "Bearer invalid");

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
        assertThat(response.body()).contains("\"code\":\"SANDBOX_INVALID_TOKEN\"");
    }

    @Test
    @DisplayName("Un token vencido responde 401 con SANDBOX_TOKEN_EXPIRED")
    void expiredTokenIsUnauthorizedProblem() throws Exception {
        final HttpResponse<String> response = get(AGENT_ROUTE, "Bearer expired");

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("\"code\":\"SANDBOX_TOKEN_EXPIRED\"");
    }

    @Test
    @DisplayName("Si no se pueden obtener las claves de GitHub responde 503")
    void jwksUnavailableIsServiceUnavailable() throws Exception {
        final HttpResponse<String> response = get(AGENT_ROUTE, "Bearer jwks");

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).contains("\"code\":\"SERVICE_UNAVAILABLE\"");
    }

    @Test
    @DisplayName("Una excepcion que ningun handler mapea responde 500 y no un 200 vacio")
    void unmappedFailureIsServerErrorNotOk() throws Exception {
        final HttpResponse<String> response = get(AGENT_ROUTE, "Bearer boom");

        assertThat(response.statusCode()).isEqualTo(500);
    }

    @Test
    @DisplayName("Un Bearer ajeno no cierra el ping publico")
    void strayBearerDoesNotCloseThePing() throws Exception {
        assertThat(get("/api/sandbox/public/ping", "Bearer invalid").statusCode()).isEqualTo(200);
    }

    private HttpResponse<String> get(final String path, final String authorization) throws Exception {
        final HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .GET();
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @TestConfiguration
    static class StubConfig {

        @Bean
        @Primary
        AgentAuthenticator stubAuthenticator() {
            return header -> switch (header) {
                case "Bearer ok" -> new AgentIdentity("999", 3);
                case "Bearer expired" -> throw new TokenExpiredException("expired");
                case "Bearer jwks" -> throw new JwksUnavailableException("down");
                case "Bearer boom" -> throw new IllegalStateException("unexpected");
                default -> throw new InvalidTokenException("bad");
            };
        }

        @Bean
        ProbeController probeController() {
            return new ProbeController();
        }
    }

    @RestController
    static class ProbeController {

        @GetMapping(AGENT_ROUTE)
        String probe(@AuthenticationPrincipal final AgentIdentity identity) {
            return identity.runId() + ":" + identity.runAttempt();
        }
    }
}
