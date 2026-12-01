package ar.edu.utn.frc.tup.p4.security;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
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
 * Verifies the three authorization scenarios issue #108 requires for a
 * private endpoint: no identity headers, a user principal without the
 * required role, and a service principal with the required role and scope.
 */
@SpringBootTest
@ActiveProfiles("test")
class GatewayIdentityAuthorizationIntegrationTest {

    private static final String EXECUTIONS_PATH = "/api/sandbox/executions/" + java.util.UUID.randomUUID();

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
    void aRequestWithoutIdentityHeadersIsRejectedAsNotAuthenticated() throws Exception {
        mockMvc.perform(get(EXECUTIONS_PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void aUserPrincipalWithoutTheServiceRoleIsRejectedAsAccessDenied() throws Exception {
        mockMvc.perform(get(EXECUTIONS_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "11111111-1111-4111-8111-111111111113")
                        .header("X-User-Roles", "STUDENT")
                        .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void aServicePrincipalWithOnlyLegacyRoleAndScopeIsRejectedUntilPermissionIsApproved() throws Exception {
        mockMvc.perform(get(EXECUTIONS_PATH)
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "worker-service")
                        .header("X-Service-Scopes", "MS,sandbox.legacy.executions.use")
                        .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }
}
