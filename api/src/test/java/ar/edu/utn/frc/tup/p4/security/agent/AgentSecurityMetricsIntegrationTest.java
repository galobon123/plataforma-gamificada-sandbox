package ar.edu.utn.frc.tup.p4.security.agent;

import ar.edu.utn.frc.tup.p4.security.agent.oidc.InvalidTokenException;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.JwksUnavailableException;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.TokenExpiredException;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration test verifying that agent security rejection counters (HU-3.1 / issue #405)
 * are incremented on actual HTTP requests and exposed in Actuator/Prometheus metrics.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.security.agent-rate-limit.max-requests=2",
                "app.security.agent-rate-limit.window-seconds=60",
                "management.server.port=0"
        })
@ActiveProfiles("test")
@Import(AgentSecurityMetricsIntegrationTest.IntegrationTestConfig.class)
class AgentSecurityMetricsIntegrationTest {

    private static final String JOB_ROUTE = "/api/sandbox/public/grading-jobs/%d/security-probe";
    private static final String PROMETHEUS_ENDPOINT = "/actuator/prometheus";

    @LocalServerPort
    private int port;

    @Value("${local.management.port}")
    private int managementPort;

    @Autowired
    private MeterRegistry meterRegistry;

    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    @DisplayName("Peticion sin token incrementa security.agent.token_rejected con cause=missing_token")
    void missingTokenIncrementsMissingTokenMetric() throws Exception {
        final double before = countOf(AgentSecurityMetrics.TOKEN_REJECTED, AgentSecurityMetrics.CAUSE_MISSING_TOKEN);

        final HttpResponse<String> response = get(port, JOB_ROUTE.formatted(501), null);
        assertThat(response.statusCode()).isEqualTo(401);

        final double after = countOf(AgentSecurityMetrics.TOKEN_REJECTED, AgentSecurityMetrics.CAUSE_MISSING_TOKEN);
        assertThat(after - before).isEqualTo(1.0);
    }

    @Test
    @DisplayName("Token invalido incrementa security.agent.token_rejected con cause=invalid")
    void invalidTokenIncrementsInvalidMetric() throws Exception {
        final double before = countOf(AgentSecurityMetrics.TOKEN_REJECTED, AgentSecurityMetrics.CAUSE_INVALID);

        final HttpResponse<String> response = get(port, JOB_ROUTE.formatted(502), "Bearer invalid");
        assertThat(response.statusCode()).isEqualTo(401);

        final double after = countOf(AgentSecurityMetrics.TOKEN_REJECTED, AgentSecurityMetrics.CAUSE_INVALID);
        assertThat(after - before).isEqualTo(1.0);
    }

    @Test
    @DisplayName("Token vencido incrementa security.agent.token_rejected con cause=expired")
    void expiredTokenIncrementsExpiredMetric() throws Exception {
        final double before = countOf(AgentSecurityMetrics.TOKEN_REJECTED, AgentSecurityMetrics.CAUSE_EXPIRED);

        final HttpResponse<String> response = get(port, JOB_ROUTE.formatted(503), "Bearer expired");
        assertThat(response.statusCode()).isEqualTo(401);

        final double after = countOf(AgentSecurityMetrics.TOKEN_REJECTED, AgentSecurityMetrics.CAUSE_EXPIRED);
        assertThat(after - before).isEqualTo(1.0);
    }

    @Test
    @DisplayName("Falla de JWKS incrementa security.agent.token_rejected con cause=jwks_unavailable")
    void jwksUnavailableIncrementsJwksUnavailableMetric() throws Exception {
        final double before = countOf(AgentSecurityMetrics.TOKEN_REJECTED, AgentSecurityMetrics.CAUSE_JWKS_UNAVAILABLE);

        final HttpResponse<String> response = get(port, JOB_ROUTE.formatted(504), "Bearer jwks");
        assertThat(response.statusCode()).isEqualTo(503);

        final double after = countOf(AgentSecurityMetrics.TOKEN_REJECTED, AgentSecurityMetrics.CAUSE_JWKS_UNAVAILABLE);
        assertThat(after - before).isEqualTo(1.0);
    }

    @Test
    @DisplayName("Superar el rate limit responde 429 e incrementa security.agent.rate_limited exactamente una vez")
    void exceedingRateLimitIncrementsRateLimitedMetric() throws Exception {
        final double before = meterRegistry.get(AgentSecurityMetrics.RATE_LIMITED).counter().count();

        // 2 requests allowed
        assertThat(get(port, JOB_ROUTE.formatted(505), "Bearer ok").statusCode()).isEqualTo(200);
        assertThat(get(port, JOB_ROUTE.formatted(505), "Bearer ok").statusCode()).isEqualTo(200);

        // 3rd request rate limited (429)
        final HttpResponse<String> rejected = get(port, JOB_ROUTE.formatted(505), "Bearer ok");
        assertThat(rejected.statusCode()).isEqualTo(429);

        final double after = meterRegistry.get(AgentSecurityMetrics.RATE_LIMITED).counter().count();
        assertThat(after - before).isEqualTo(1.0);
    }

    @Test
    @DisplayName("Endpoint /actuator/prometheus expone las metricas de seguridad del agente")
    void prometheusEndpointExposesSecurityMetrics() throws Exception {
        // Trigger at least one rejection to ensure counters are present in scrape
        get(port, JOB_ROUTE.formatted(506), "Bearer expired");

        final HttpResponse<String> scrape = get(managementPort, PROMETHEUS_ENDPOINT, null);
        assertThat(scrape.statusCode()).isEqualTo(200);
        assertThat(scrape.body())
                .contains("security_agent_rate_limited_total")
                .contains("security_agent_token_rejected_total");
    }

    private double countOf(final String meterName, final String cause) {
        return meterRegistry.find(meterName)
                .tag(AgentSecurityMetrics.TAG_CAUSE, cause)
                .counter() != null
                ? meterRegistry.get(meterName).tag(AgentSecurityMetrics.TAG_CAUSE, cause).counter().count()
                : 0.0;
    }

    private HttpResponse<String> get(final int targetPort, final String path, final String authHeader) throws Exception {
        final HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://localhost:" + targetPort + path));
        if (authHeader != null) {
            req.header("Authorization", authHeader);
        }
        return client.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    @TestConfiguration
    static class IntegrationTestConfig {

        @Bean
        @Primary
        AgentAuthenticator stubAuthenticator() {
            return header -> switch (header) {
                case "Bearer ok" -> new AgentIdentity("agent-run-1", 1);
                case "Bearer expired" -> throw new TokenExpiredException("expired");
                case "Bearer jwks" -> throw new JwksUnavailableException("down");
                default -> throw new InvalidTokenException("bad");
            };
        }

        @Bean
        SecurityProbeController probeController() {
            return new SecurityProbeController();
        }
    }

    @RestController
    static class SecurityProbeController {

        @GetMapping("/api/sandbox/public/grading-jobs/{id}/security-probe")
        String probe(@PathVariable("id") final long id) {
            return "job-" + id;
        }
    }
}
