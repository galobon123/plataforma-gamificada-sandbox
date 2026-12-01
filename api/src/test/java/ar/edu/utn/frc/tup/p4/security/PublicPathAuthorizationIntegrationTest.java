package ar.edu.utn.frc.tup.p4.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Issue #220: the platform chain opens only the public ping. Any other route
 * under the public prefix (outside the agent routes, which have their own
 * chain) is denied until someone opens it on purpose.
 */
@SpringBootTest
@ActiveProfiles("test")
class PublicPathAuthorizationIntegrationTest {

    private static final String UNKNOWN_PUBLIC_ROUTE = "/api/sandbox/public/not-a-route";

    @Autowired
    private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    void anUnknownPublicRouteWithoutIdentityIsRejectedAsNotAuthenticated() throws Exception {
        mockMvc.perform(get(UNKNOWN_PUBLIC_ROUTE))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void anUnknownPublicRouteIsDeniedEvenWithIdentityHeaders() throws Exception {
        mockMvc.perform(get(UNKNOWN_PUBLIC_ROUTE)
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "worker-service")
                        .header("X-Service-Scopes", "MS,sandbox.executions.use"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void thePublicPingStillAnswersAnonymously() throws Exception {
        mockMvc.perform(get("/api/sandbox/public/ping"))
                .andExpect(status().isOk());
    }
}
