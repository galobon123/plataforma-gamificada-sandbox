package ar.edu.utn.frc.tup.p4.security.agent;

import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #225: sobre HTTP real (el container re-despacha a /error con
 * DispatcherType.ERROR), el status original de un error llega al cliente en
 * vez de quedar enmascarado como 401 o 500, y /error pedido directo sigue
 * sin ser anonimo.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import({AgentAuthenticationIntegrationTest.StubConfig.class, ErrorDispatchStatusIntegrationTest.ProbeConfig.class})
class ErrorDispatchStatusIntegrationTest {

    private static final String AGENT_PREFIX = "/api/sandbox/public/grading-jobs";
    private static final String AGENT_ROUTE = AGENT_PREFIX + "/probe";
    private static final String AGENT_SEND_ERROR = AGENT_PREFIX + "/send-error-probe";
    private static final String AGENT_STATUS_EXCEPTION = AGENT_PREFIX + "/status-exception-probe";
    private static final String PLATFORM_SEND_ERROR = "/api/sandbox/send-error-probe";
    private static final Map<String, String> AGENT = Map.of("Authorization", "Bearer ok");
    private static final Map<String, String> SERVICE = Map.of(
            "X-Principal-Type", "service",
            "X-Service-Id", "worker-service",
            "X-Service-Scopes", "MS,sandbox.executions.use",
            "X-Organization-Id", "11111111-1111-4111-8111-111111111111");

    @LocalServerPort
    private int port;

    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    @DisplayName("Un sendError(409) en una ruta del agente autenticada responde 409, no 401")
    void agentSendErrorKeepsItsStatus() throws Exception {
        assertThat(send("GET", AGENT_SEND_ERROR, AGENT).statusCode()).isEqualTo(409);
    }

    // Issue #287 (rule 9): the container's error dispatch is problem+json too,
    // not Boot's {timestamp,status,error,path}, and names the original path.
    @Test
    @DisplayName("Un sendError(409) responde problem+json con el codigo de su status y el path original")
    void sendErrorIsAProblemAboutTheOriginalPath() throws Exception {
        final HttpResponse<String> response = send("GET", PLATFORM_SEND_ERROR, SERVICE);

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
        assertThat(response.body()).contains("\"code\":\"CONFLICT\"")
                .contains("\"instance\":\"" + PLATFORM_SEND_ERROR + "\"")
                .contains("\"params\":{}", "\"errors\":[]", "\"timestamp\":\"")
                .doesNotContain("\"error\":", "\"path\":");
    }

    @Test
    @DisplayName("Un rechazo del firewall responde problem+json BAD_REQUEST")
    void firewallRejectionIsAProblem() throws Exception {
        final HttpResponse<String> response = send("GET", AGENT_ROUTE + ";x=1", AGENT);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
        assertThat(response.body()).contains("\"code\":\"BAD_REQUEST\"");
    }

    @Test
    @DisplayName("Una ruta del agente sin token responde 401 problem+json, no un cuerpo vacio")
    void agentRouteWithoutTokenIsAProblem() throws Exception {
        final HttpResponse<String> response = send("GET", AGENT_ROUTE, Map.of());

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
        assertThat(response.body()).contains("\"code\":\"UNAUTHENTICATED\"")
                .contains("An OIDC token is required");
    }

    @Test
    @DisplayName("Un sendError(409) en una ruta de plataforma con headers validos responde 409, no 401")
    void platformSendErrorKeepsItsStatus() throws Exception {
        assertThat(send("GET", PLATFORM_SEND_ERROR, SERVICE).statusCode()).isEqualTo(409);
    }

    @Test
    @DisplayName("Una ResponseStatusException(409) responde 409 problem+json, no 500")
    void responseStatusExceptionKeepsItsStatus() throws Exception {
        final HttpResponse<String> response = send("GET", AGENT_STATUS_EXCEPTION, AGENT);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(409);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
        assertThat(response.body()).contains("\"code\":\"CONFLICT\"");
    }

    @Test
    @DisplayName("Un POST a una ruta del agente solo GET responde 405 problem+json, no 500")
    void wrongMethodOnAnAgentRouteIsMethodNotAllowed() throws Exception {
        final HttpResponse<String> response = send("POST", AGENT_ROUTE, AGENT);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(405);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
        assertThat(response.headers().firstValue("Allow").orElse("")).contains("GET");
        assertThat(response.body()).contains("\"code\":\"METHOD_NOT_ALLOWED\"");
    }

    @Test
    @DisplayName("Un POST al ping publico responde 405, no 500")
    void wrongMethodOnThePublicPingIsMethodNotAllowed() throws Exception {
        assertThat(send("POST", "/api/sandbox/public/ping", Map.of()).statusCode()).isEqualTo(405);
    }

    @Test
    @DisplayName("Un ';' en el path lo rechaza el firewall con 400, no 401")
    void semicolonInThePathIsBadRequest() throws Exception {
        assertThat(send("GET", AGENT_ROUTE + ";x=1", AGENT).statusCode()).isEqualTo(400);
    }

    @Test
    @DisplayName("Un '//' en el path lo rechaza el firewall con 400, no 401")
    void doubleSlashInThePathIsBadRequest() throws Exception {
        assertThat(send("GET", AGENT_PREFIX + "//probe", AGENT).statusCode()).isEqualTo(400);
    }

    @Test
    @DisplayName("GET /error sin credenciales sigue sin ser anonimo")
    void directErrorRequestStillNeedsAuthentication() throws Exception {
        assertThat(send("GET", "/error", Map.of()).statusCode()).isEqualTo(401);
    }

    // With service headers and no token, the platform chain would answer 403
    // (denyAll on the public path); the agent chain answers 401.
    @Test
    @DisplayName("Con barra final la ruta sigue en la cadena del agente")
    void trailingSlashStaysOnTheAgentChain() throws Exception {
        assertThat(send("GET", AGENT_ROUTE + "/", SERVICE).statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("Con un guion codificado la ruta sigue en la cadena del agente")
    void encodedDashStaysOnTheAgentChain() throws Exception {
        assertThat(send("GET", "/api/sandbox/public/grading%2Djobs/probe", SERVICE).statusCode()).isEqualTo(401);
    }

    private HttpResponse<String> send(final String method, final String path,
            final Map<String, String> headers) throws Exception {
        final HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        headers.forEach(request::header);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @TestConfiguration
    static class ProbeConfig {

        @Bean
        ErrorProbeController errorProbeController() {
            return new ErrorProbeController();
        }
    }

    @RestController
    static class ErrorProbeController {

        @GetMapping(AGENT_SEND_ERROR)
        void agentSendError(final HttpServletResponse response) throws IOException {
            response.sendError(HttpStatus.CONFLICT.value());
        }

        @GetMapping(AGENT_STATUS_EXCEPTION)
        void agentStatusException() {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The job is already claimed.");
        }

        @GetMapping(PLATFORM_SEND_ERROR)
        void platformSendError(final HttpServletResponse response) throws IOException {
            response.sendError(HttpStatus.CONFLICT.value());
        }
    }
}
