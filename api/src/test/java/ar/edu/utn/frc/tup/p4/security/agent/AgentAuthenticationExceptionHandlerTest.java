package ar.edu.utn.frc.tup.p4.security.agent;

import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.TokenAlreadyUsedException;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.InvalidTokenException;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.JwksUnavailableException;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.TokenExpiredException;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.UnknownKeyIdException;
import ar.edu.utn.frc.tup.p4.shared.errors.GlobalExceptionHandler;
import ar.edu.utn.frc.tup.p4.shared.errors.TestProblems;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Issue #220: inside the api the agent advice sits next to the shared
 * GlobalExceptionHandler, whose Exception catch-all would turn every token failure
 * into a 500 if Spring MVC consulted it first. The shared handler is registered
 * first here on purpose: only the agent advice's own order can put it ahead.
 */
@ExtendWith(OutputCaptureExtension.class)
class AgentAuthenticationExceptionHandlerTest {

    private MockMvc mockMvc;
    private MeterRegistry meterRegistry;
    private AgentSecurityMetrics metrics;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        metrics = new AgentSecurityMetrics(meterRegistry);
        mockMvc = MockMvcBuilders.standaloneSetup(new FailingController())
                .setControllerAdvice(new GlobalExceptionHandler(TestProblems.factory()),
                        new AgentAuthenticationExceptionHandler(TestProblems.factory(), metrics))
                .build();
    }

    @Test
    @DisplayName("Un token invalido responde 401 SANDBOX_INVALID_TOKEN aunque el handler compartido tenga un catch-all")
    void invalidTokenWinsOverTheSharedCatchAll() throws Exception {
        mockMvc.perform(get("/probe/invalid"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_INVALID_TOKEN"))
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/sandbox-invalid-token"))
                .andExpect(jsonPath("$.instance").value("/probe/invalid"));

        assertThat(meterRegistry.get(AgentSecurityMetrics.TOKEN_REJECTED)
                .tag(AgentSecurityMetrics.TAG_CAUSE, AgentSecurityMetrics.CAUSE_INVALID)
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("Un token vencido responde 401 SANDBOX_TOKEN_EXPIRED e incrementa la metrica con causa expired")
    void expiredTokenWinsOverTheSharedCatchAll() throws Exception {
        mockMvc.perform(get("/probe/expired"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SANDBOX_TOKEN_EXPIRED"));

        assertThat(meterRegistry.get(AgentSecurityMetrics.TOKEN_REJECTED)
                .tag(AgentSecurityMetrics.TAG_CAUSE, AgentSecurityMetrics.CAUSE_EXPIRED)
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("Un token por job ya usado responde 401 SANDBOX_TOKEN_ALREADY_USED e incrementa causa already_used")
    void alreadyUsedTokenIsUnauthorizedWithItsOwnCode() throws Exception {
        mockMvc.perform(get("/probe/used"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_TOKEN_ALREADY_USED"))
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/sandbox-token-already-used"));

        assertThat(meterRegistry.get(AgentSecurityMetrics.TOKEN_REJECTED)
                .tag(AgentSecurityMetrics.TAG_CAUSE, AgentSecurityMetrics.CAUSE_ALREADY_USED)
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("Un token revocado responde 401 e incrementa la metrica con causa revoked")
    void revokedTokenIncrementsMetricWithCauseRevoked() throws Exception {
        mockMvc.perform(get("/probe/revoked"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SANDBOX_INVALID_TOKEN"));

        assertThat(meterRegistry.get(AgentSecurityMetrics.TOKEN_REJECTED)
                .tag(AgentSecurityMetrics.TAG_CAUSE, AgentSecurityMetrics.CAUSE_REVOKED)
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("Un kid desconocido responde 401 SANDBOX_UNKNOWN_KEY_ID e incrementa causa unknown_key")
    void unknownKeyIdWinsOverTheSharedCatchAll() throws Exception {
        mockMvc.perform(get("/probe/unknown-kid"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SANDBOX_UNKNOWN_KEY_ID"));

        assertThat(meterRegistry.get(AgentSecurityMetrics.TOKEN_REJECTED)
                .tag(AgentSecurityMetrics.TAG_CAUSE, AgentSecurityMetrics.CAUSE_UNKNOWN_KEY)
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("Sin las claves de GitHub responde 503 SERVICE_UNAVAILABLE e incrementa causa jwks_unavailable")
    void jwksUnavailableWinsOverTheSharedCatchAll() throws Exception {
        mockMvc.perform(get("/probe/jwks"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
                .andExpect(jsonPath("$.params.dependency").value("github"));

        assertThat(meterRegistry.get(AgentSecurityMetrics.TOKEN_REJECTED)
                .tag(AgentSecurityMetrics.TAG_CAUSE, AgentSecurityMetrics.CAUSE_JWKS_UNAVAILABLE)
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("Un token rechazado deja en el log el codigo, el motivo y la ruta, para diagnosticar el 401")
    void rejectedTokenLogsTheCodeTheReasonAndThePath(final CapturedOutput output) throws Exception {
        mockMvc.perform(get("/probe/claim")).andExpect(status().isUnauthorized());

        assertThat(output.getOut())
                .contains("WARN")
                .contains("SANDBOX_INVALID_TOKEN")
                .contains("Invalid repository_id claim: expected 1407685213 but got 42")
                .contains("/probe/claim");
    }

    @Test
    @DisplayName("Cada tipo de rechazo del token queda en el log con su codigo")
    void everyTokenFailureIsLoggedWithItsCode(final CapturedOutput output) throws Exception {
        mockMvc.perform(get("/probe/expired"));
        mockMvc.perform(get("/probe/unknown-kid"));
        mockMvc.perform(get("/probe/jwks"));

        assertThat(output.getOut()).contains("SANDBOX_TOKEN_EXPIRED", "SANDBOX_UNKNOWN_KEY_ID", "SERVICE_UNAVAILABLE");
    }

    @Test
    @DisplayName("El log nunca incluye la causa: el mensaje del parser puede citar el payload del token")
    void theCauseIsNeverLogged(final CapturedOutput output) throws Exception {
        mockMvc.perform(get("/probe/parse")).andExpect(status().isUnauthorized());

        assertThat(output.getOut())
                .contains("Failed to decode or parse JWT payload")
                .doesNotContain("payload-fragment-from-the-token");
    }

    @Test
    @DisplayName("Un job que supero su tope responde 429 RATE_LIMITED con Retry-After e incrementa la metrica")
    void rateLimitedJobAnswersTooManyRequestsWithRetryAfter() throws Exception {
        mockMvc.perform(get("/probe/rate-limited"))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string("Retry-After", "17"))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/rate-limited"))
                .andExpect(jsonPath("$.params.retryAfterSeconds").value(17));

        assertThat(meterRegistry.get(AgentSecurityMetrics.RATE_LIMITED).counter().count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("Un 429 deja un WARN con la URI y el Retry-After")
    void rateLimitedJobIsLogged(final CapturedOutput output) throws Exception {
        mockMvc.perform(get("/probe/rate-limited"));

        assertThat(output.getOut())
                .contains("Agent request rate limited on /probe/rate-limited")
                .contains("retry after 17s");
    }

    @Test
    @DisplayName("Cualquier otra excepcion sigue llegando al handler compartido")
    void otherFailuresStillReachTheSharedHandler() throws Exception {
        mockMvc.perform(get("/probe/other"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
    }

    @RestController
    static final class FailingController {

        @GetMapping("/probe/{failure}")
        String fail(@PathVariable final String failure) {
            throw switch (failure) {
                case "invalid" -> new InvalidTokenException("bad");
                case "revoked" -> new InvalidTokenException("Job token was revoked");
                case "used" -> new TokenAlreadyUsedException("used");
                case "expired" -> new TokenExpiredException("expired");
                case "unknown-kid" -> new UnknownKeyIdException("Unknown key ID: x");
                case "jwks" -> new JwksUnavailableException("down");
                case "rate-limited" -> new AgentRateLimitedException(17L);
                case "claim" -> new InvalidTokenException(
                        "Invalid repository_id claim: expected 1407685213 but got 42");
                case "parse" -> new InvalidTokenException("Failed to decode or parse JWT payload",
                        new IllegalStateException("payload-fragment-from-the-token"));
                default -> new IllegalStateException("unexpected");
            };
        }
    }
}
