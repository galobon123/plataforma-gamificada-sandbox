package ar.edu.utn.frc.tup.p4.grading.adapter.controller.tool;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.p4.authz.PermissionSource;
import ar.edu.utn.frc.tup.p4.security.TestTeacherIdentity;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "authz.mode=on")
@ActiveProfiles("test")
@Import(GradingToolsAuthzModeOnTest.PermissionSourceConfiguration.class)
class GradingToolsAuthzModeOnTest {

    private static final String BASE_PATH = "/api/sandbox/grading/tools";
    private static final String CATALOG_PERMISSION = "sandbox.grading-config.read";

    @Autowired
    private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @BeforeEach
    void setUpMockMvc() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    void professorWithCatalogPermissionCanListToolsInOwnOrganization() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(get(BASE_PATH)))
                .andExpect(status().isOk());
    }

    @Test
    void professorWithoutCatalogPermissionIsDeniedInOwnOrganization() throws Exception {
        mockMvc.perform(get(BASE_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "33333333-3333-4333-8333-333333333333")
                        .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header("X-User-Roles", TestTeacherIdentity.TEACHER_ROLE))
                .andExpect(status().isForbidden());
    }

    @Test
    void permissionSnapshotFromAnotherOrganizationIsDenied() throws Exception {
        mockMvc.perform(get(BASE_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", TestTeacherIdentity.USER_ID)
                        .header("X-Organization-Id", UUID.fromString("22222222-2222-4222-8222-222222222222").toString())
                        .header("X-User-Roles", TestTeacherIdentity.TEACHER_ROLE))
                .andExpect(status().isForbidden());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class PermissionSourceConfiguration {

        @Bean
        PermissionSource testPermissionSource() {
            return userId -> {
                Set<String> permissions = TestTeacherIdentity.USER_ID.equals(userId.toString())
                        ? Set.of(CATALOG_PERMISSION) : Set.of();
                return new PermissionSnapshot(userId, TestOrganizationIds.ORGANIZATION_ID, 1L, permissions);
            };
        }
    }
}
