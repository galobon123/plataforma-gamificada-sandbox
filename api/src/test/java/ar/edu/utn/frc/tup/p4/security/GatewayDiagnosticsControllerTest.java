package ar.edu.utn.frc.tup.p4.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies the diagnostic endpoints the gateway integration round trip
 * exercises (skill {@code integrate-micro-gateway}, script
 * {@code test-round-trip.sh}): an anonymous public ping that ignores a
 * spoofed role header, an authenticated whoami, and a service-only internal
 * endpoint gated by the same role/scope as the real API.
 */
@SpringBootTest
@ActiveProfiles("test")
class GatewayDiagnosticsControllerTest {

    /** Exact top-level key set every diagnostic endpoint must expose (snake_case wire). */
    private static final String[] BODY_KEYS = {"service", "path", "received_headers", "principal", "authorities"};

    @Autowired
    private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    private static void assertExactSnakeCaseKeysOf(final MvcResult result) throws Exception {
        final JsonNode body = new ObjectMapper().readTree(result.getResponse().getContentAsString());
        assertThat(body.fieldNames()).toIterable().containsExactlyInAnyOrder(BODY_KEYS);
        assertThat(body.has("receivedHeaders")).isFalse();
    }

    @Test
    void pingIsPublicAndDoesNotPropagateASpoofedRoleHeader() throws Exception {
        mockMvc.perform(get("/api/sandbox/public/ping")
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorities").isEmpty())
                .andDo(GatewayDiagnosticsControllerTest::assertExactSnakeCaseKeysOf);
    }

    @Test
    void whoamiReturnsTheAuthenticatedUserPrincipal() throws Exception {
        mockMvc.perform(get("/api/sandbox/whoami")
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "student-1")
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.principal").value("student-1"))
                .andExpect(jsonPath("$.received_headers['X-User-Id']").value("student-1"))
                .andDo(GatewayDiagnosticsControllerTest::assertExactSnakeCaseKeysOf);
    }

    @Test
    void whoamiWithoutIdentityHeadersIsRejectedAsNotAuthenticated() throws Exception {
        mockMvc.perform(get("/api/sandbox/whoami"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void internalRejectsServiceUntilAnApprovedPermissionAndScopeExist() throws Exception {
        mockMvc.perform(get("/api/sandbox/internal")
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "worker-service")
                        .header("X-Service-Scopes", "MS,sandbox.executions.use"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void internalRejectsAUserPrincipalAsAccessDenied() throws Exception {
        mockMvc.perform(get("/api/sandbox/internal")
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "student-1")
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }
}
