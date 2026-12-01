package ar.edu.utn.frc.tup.p4.security.agent;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #220: the agent routes and the Gateway-header routes share one process.
 * Over real HTTP (so servlet-level filters run too), forged X-* headers must never
 * open an agent route nor replace the identity of an authenticated CI run, and the
 * public ping keeps answering anonymously.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(AgentAuthenticationIntegrationTest.StubConfig.class)
class AgentChainIsolationIntegrationTest {

    private static final String AGENT_ROUTE = "/api/sandbox/public/grading-jobs/probe";
    private static final Map<String, String> FORGED_USER = Map.of(
            "X-Principal-Type", "user",
            "X-User-Id", "admin",
            "X-User-Roles", "ADMIN",
            "X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString());
    private static final Map<String, String> FORGED_SERVICE = Map.of(
            "X-Principal-Type", "service",
            "X-Service-Id", "worker-service",
            "X-Service-Scopes", "MS,sandbox.executions.use");

    @LocalServerPort
    private int port;

    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    @DisplayName("Forged user identity headers without a token do not open an agent route")
    void forgedIdentityHeadersWithoutATokenAreUnauthorized() throws Exception {
        assertThat(get(AGENT_ROUTE, FORGED_USER).statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("Forged service identity headers without a token do not open an agent route")
    void forgedServiceHeadersWithoutATokenAreUnauthorized() throws Exception {
        assertThat(get(AGENT_ROUTE, FORGED_SERVICE).statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("Forged X-* headers do not replace the run identity when a token is valid")
    void forgedHeadersDoNotReplaceTheRunIdentity() throws Exception {
        final Map<String, String> headers = new HashMap<>(FORGED_USER);
        headers.put("Authorization", "Bearer ok");

        final HttpResponse<String> response = get(AGENT_ROUTE, headers);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("999:3");
    }

    @Test
    @DisplayName("The public ping responds without credentials")
    void publicPingAnswersWithoutCredentials() throws Exception {
        assertThat(get("/api/sandbox/public/ping", Map.of()).statusCode()).isEqualTo(200);
    }

    private HttpResponse<String> get(final String path, final Map<String, String> headers) throws Exception {
        final HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .GET();
        headers.forEach(request::header);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
