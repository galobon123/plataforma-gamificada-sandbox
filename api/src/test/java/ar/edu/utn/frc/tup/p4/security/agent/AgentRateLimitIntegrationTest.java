package ar.edu.utn.frc.tup.p4.security.agent;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU-3.1-T10: over real HTTP, the per-job limit sits on the agent chain only.
 * A job over its limit gets 429 with Retry-After while other jobs keep working,
 * forged tokens never use up a job's quota, and the G05 routes and the public
 * ping are never limited.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "app.security.agent-rate-limit.max-requests=" + AgentRateLimitIntegrationTest.MAX,
            "app.security.agent-rate-limit.window-seconds=60"
        })
@ActiveProfiles("test")
@Import({AgentAuthenticationIntegrationTest.StubConfig.class, AgentRateLimitIntegrationTest.ProbeConfig.class})
class AgentRateLimitIntegrationTest {

    static final int MAX = 3;

    private static final String JOB_ROUTE = "/api/sandbox/public/grading-jobs/%d/rate-probe";
    private static final Map<String, String> VALID = Map.of("Authorization", "Bearer ok");
    private static final Map<String, String> FORGED = Map.of("Authorization", "Bearer forged");

    @LocalServerPort
    private int port;

    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    @DisplayName("El pedido que supera el tope del job responde 429 RATE_LIMITED con Retry-After y otro job sigue en 200")
    void jobOverTheLimitIsRejectedWhileOtherJobsKeepWorking() throws Exception {
        for (int i = 0; i < MAX; i++) {
            assertThat(get(JOB_ROUTE.formatted(101), VALID).statusCode()).isEqualTo(200);
        }

        final HttpResponse<String> rejected = get(JOB_ROUTE.formatted(101), VALID);

        assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(429);
        assertThat(rejected.headers().firstValue("Retry-After")).hasValueSatisfying(
                seconds -> assertThat(Long.parseLong(seconds)).isBetween(1L, 60L));
        assertThat(rejected.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(rejected.body()).contains("\"code\":\"RATE_LIMITED\"");
        assertThat(get(JOB_ROUTE.formatted(102), VALID).statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("Los pedidos con token falso responden 401 y no consumen el cupo del job")
    void forgedTokensDoNotUseUpTheJobQuota() throws Exception {
        for (int i = 0; i < MAX + 2; i++) {
            assertThat(get(JOB_ROUTE.formatted(201), FORGED).statusCode()).isEqualTo(401);
        }

        assertThat(get(JOB_ROUTE.formatted(201), VALID).statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("Las rutas de G05 y el ping publico nunca responden 429")
    void routesOutsideTheAgentChainAreNeverLimited() throws Exception {
        for (int i = 0; i < MAX + 2; i++) {
            assertThat(get("/api/sandbox/public/ping", Map.of()).statusCode()).isEqualTo(200);
            assertThat(get("/api/sandbox/executions/x", Map.of()).statusCode()).isNotEqualTo(429);
        }
    }

    private HttpResponse<String> get(final String path, final Map<String, String> headers) throws Exception {
        final HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .GET();
        headers.forEach(request::header);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @TestConfiguration
    static class ProbeConfig {

        @Bean
        RateProbeController rateProbeController() {
            return new RateProbeController();
        }
    }

    @RestController
    static class RateProbeController {

        @GetMapping("/api/sandbox/public/grading-jobs/{id}/rate-probe")
        String probe(@PathVariable("id") final long id) {
            return "ok:" + id;
        }
    }
}
