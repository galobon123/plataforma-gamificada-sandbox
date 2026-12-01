package ar.edu.utn.frc.tup.p4.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
@Import(TeacherAdminAuthorizationIntegrationTest.TestControllerConfiguration.class)
class TeacherAdminAuthorizationIntegrationTest {

    private static final String TEACHER_PATH = "/test/roles/teacher";
    private static final String ADMIN_PATH = "/test/roles/admin";

    @TestConfiguration
    static class TestControllerConfiguration {
        @Bean
        TestRoleController testRoleController() {
            return new TestRoleController();
        }
    }

    @RestController
    @RequestMapping("/test/roles")
    static class TestRoleController {

        @GetMapping("/teacher")
        @PreAuthorize(RoleExpressions.REQUIRES_TEACHER)
        public String teacherEndpoint() {
            return "teacher-ok";
        }

        @GetMapping("/admin")
        @PreAuthorize(RoleExpressions.REQUIRES_ADMIN)
        public String adminEndpoint() {
            return "admin-ok";
        }
    }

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
    @DisplayName("Petición sin headers de identidad es rechazada con 401 UNAUTHENTICATED como problem+json")
    void requestWithoutIdentityHeadersIsRejectedAsNotAuthenticated() throws Exception {
        mockMvc.perform(get(TEACHER_PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        mockMvc.perform(get(ADMIN_PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @DisplayName("Rol STUDENT es rechazado con 403 FORBIDDEN como problem+json en teacher y admin")
    void studentRoleIsRejectedAsAccessDeniedOnBothEndpoints() throws Exception {
        mockMvc.perform(get(TEACHER_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "student-1")
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mockMvc.perform(get(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "student-1")
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("PROFESSOR da 200 en teacher y 403 FORBIDDEN en admin")
    void professorRoleIsAcceptedOnTeacherAndRejectedOnAdmin() throws Exception {
        mockMvc.perform(get(TEACHER_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "prof-1")
                        .header("X-User-Roles", "PROFESSOR"))
                .andExpect(status().isOk())
                .andExpect(content().string("teacher-ok"));

        mockMvc.perform(get(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "prof-1")
                        .header("X-User-Roles", "PROFESSOR"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("ADMIN da 200 en admin y 403 FORBIDDEN en teacher")
    void adminRoleIsAcceptedOnAdminAndRejectedOnTeacher() throws Exception {
        mockMvc.perform(get(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "admin-1")
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(content().string("admin-ok"));

        mockMvc.perform(get(TEACHER_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "admin-1")
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("STUDENT,PROFESSOR da 200 en teacher")
    void studentAndProfessorRolesAreAcceptedOnTeacher() throws Exception {
        mockMvc.perform(get(TEACHER_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "user-1")
                        .header("X-User-Roles", "STUDENT,PROFESSOR"))
                .andExpect(status().isOk())
                .andExpect(content().string("teacher-ok"));
    }

    @Test
    @DisplayName("Principal de servicio MS con scope es rechazado con 403 en ambos")
    void servicePrincipalIsRejectedOnBothEndpoints() throws Exception {
        mockMvc.perform(get(TEACHER_PATH)
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "worker-1")
                        .header("X-Service-Scopes", "MS,sandbox.executions.use"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mockMvc.perform(get(ADMIN_PATH)
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "worker-1")
                        .header("X-Service-Scopes", "MS,sandbox.executions.use"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("Principal de servicio con un scope igual al nombre del rol (sin prefijo) es rechazado con 403")
    void serviceScopeNamedLikeARoleWithoutPrefixIsRejected() throws Exception {
        mockMvc.perform(get(TEACHER_PATH)
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "worker-1")
                        .header("X-Service-Scopes", "PROFESSOR"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mockMvc.perform(get(ADMIN_PATH)
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "worker-1")
                        .header("X-Service-Scopes", "ADMIN"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("Un servicio con scope ROLE_<rol> no obtiene privilegios (issue #299)")
    void serviceScopeWithRolePrefixDoesNotGrantRoleAccess() throws Exception {
        // Si el único scope es ROLE_*, al ser descartado el servicio queda sin authorities y la petición es 401
        mockMvc.perform(get(TEACHER_PATH)
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "worker-1")
                        .header("X-Service-Scopes", "ROLE_PROFESSOR"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        mockMvc.perform(get(ADMIN_PATH)
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "worker-1")
                        .header("X-Service-Scopes", "ROLE_ADMIN"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        // Si el servicio tiene scopes válidos junto a ROLE_*, el scope ROLE_* se descarta y el acceso es 403
        mockMvc.perform(get(TEACHER_PATH)
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "worker-1")
                        .header("X-Service-Scopes", "MS,ROLE_PROFESSOR"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mockMvc.perform(get(ADMIN_PATH)
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "worker-1")
                        .header("X-Service-Scopes", "MS,ROLE_ADMIN"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("Usuario con el rol escrito con el prefijo ROLE_ no queda autorizado (el filtro ya lo antepone)")
    void userRoleAlreadyPrefixedIsNotAuthorized() throws Exception {
        mockMvc.perform(get(TEACHER_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "u-1")
                        .header("X-User-Roles", "ROLE_PROFESSOR"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }
}
