package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import ar.edu.utn.frc.tup.p4.shared.errors.TestProblems;
import ar.edu.utn.frc.tup.p4.security.agent.AgentAuthenticationExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.security.PublicKey;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class UnknownKidHttpMappingIntegrationTest {

    @Test
    void unknownKidReloadsOnceAndReturnsUnauthorizedProblemDetail() throws Exception {
        final AtomicInteger fetchCount = new AtomicInteger();
        final JwksFetcher fetcher = () -> {
            fetchCount.incrementAndGet();
            return Map.of();
        };
        final JwksKeyProvider keyProvider = new ReloadableJwksCache(fetcher, Duration.ofSeconds(5));
        final MockMvc mockMvc = MockMvcBuilders
                .standaloneSetup(new JwksProbeController(keyProvider))
                .setControllerAdvice(new AgentAuthenticationExceptionHandler(TestProblems.factory()))
                .build();

        mockMvc.perform(get("/test/jwks/kid-inexistente"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("SANDBOX_UNKNOWN_KEY_ID"))
                .andExpect(jsonPath("$.detail")
                        .value("The authentication token references an unknown signing key."))
                .andExpect(jsonPath("$.instance").value("/test/jwks/kid-inexistente"));

        org.assertj.core.api.Assertions.assertThat(fetchCount).hasValue(1);
    }

    @Test
    void jwksUnavailableReturnsServiceUnavailableProblemDetail() throws Exception {
        final JwksFetcher failingFetcher = () -> {
            throw new IllegalStateException("Remote GitHub JWKS endpoint connection timed out");
        };
        final JwksKeyProvider keyProvider = new ReloadableJwksCache(failingFetcher, Duration.ofSeconds(5));
        final MockMvc mockMvc = MockMvcBuilders
                .standaloneSetup(new JwksProbeController(keyProvider))
                .setControllerAdvice(new AgentAuthenticationExceptionHandler(TestProblems.factory()))
                .build();

        mockMvc.perform(get("/test/jwks/kid-timeout"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
                .andExpect(jsonPath("$.detail")
                        .value("The authentication key provider is temporarily unavailable."))
                .andExpect(jsonPath("$.instance").value("/test/jwks/kid-timeout"));
    }

    @RestController
    static final class JwksProbeController {

        private final JwksKeyProvider keyProvider;

        JwksProbeController(final JwksKeyProvider targetKeyProvider) {
            this.keyProvider = targetKeyProvider;
        }

        @GetMapping("/test/jwks/{kid}")
        PublicKey resolveKey(@PathVariable final String kid) {
            return keyProvider.getKey(kid);
        }
    }
}
