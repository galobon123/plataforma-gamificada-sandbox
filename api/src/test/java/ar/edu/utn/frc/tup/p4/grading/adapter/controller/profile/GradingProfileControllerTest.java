package ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import ar.edu.utn.frc.tup.p4.authz.OrganizationRequestFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import javax.sql.DataSource;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class GradingProfileControllerTest {

    private static final String PROFILES_PATH = "/api/sandbox/grading/profiles";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private OrganizationRequestFilter organizationModeRequestFilter;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    private MockMvc mockMvc;

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext)
                .addFilters(organizationModeRequestFilter)
                .defaultRequest(get("/").header("X-Organization-Id",
                        TestOrganizationIds.ORGANIZATION_ID.toString()))
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @AfterEach
    void cleanUpDatabase() {
        jdbcTemplate.update("DELETE FROM grading_profile WHERE id IN ('inactive-profile', 'alpha-profile')");
        // data.sql is all idempotent MERGEs: replaying it restores every seeded profile, whatever a test deleted.
        new ResourceDatabasePopulator(new ClassPathResource("data.sql")).execute(dataSource);
    }

    @Test
    @DisplayName("Petición sin headers de identidad es rechazada con 401 UNAUTHENTICATED como problem+json")
    void requestWithoutIdentityHeadersIsRejectedAsUnauthenticated() throws Exception {
        mockMvc.perform(get(PROFILES_PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @DisplayName("Rol STUDENT es rechazado con 403 FORBIDDEN como problem+json")
    void studentRoleIsRejectedAsForbidden() throws Exception {
        mockMvc.perform(get(PROFILES_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "33333333-3333-4333-8333-333333333333")
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("Servicio con MS y sandbox.executions.use obtiene el catálogo")
    void serviceWithCanonicalScopeReturnsActiveProfiles() throws Exception {
        mockMvc.perform(get(PROFILES_PATH)
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "worker-1")
                        .header("X-Service-Scopes", "MS,sandbox.executions.use"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.profiles").isArray());
    }

    @Test
    @DisplayName("Servicio sin sandbox.executions.use es rechazado aunque envíe ROLE_PROFESSOR")
    void serviceWithoutCanonicalScopeIsRejectedAsForbidden() throws Exception {
        mockMvc.perform(get(PROFILES_PATH)
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "worker-1")
                        .header("X-Service-Scopes", "MS,ROLE_PROFESSOR"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("ADMIN no obtiene acceso al catálogo docente")
    void adminRoleIsRejectedAsForbidden() throws Exception {
        mockMvc.perform(get(PROFILES_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "admin-1")
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("PROFESSOR obtiene 200 con los perfiles dotnet10-mstest y java21-junit y estructura esperada")
    void professorRoleReturnsActiveProfilesCatalog() throws Exception {
        mockMvc.perform(get(PROFILES_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "22222222-2222-4222-8222-222222222222")
                        .header("X-User-Roles", "PROFESSOR"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.profiles[0].id").value("dotnet10-mstest"))
                .andExpect(jsonPath("$.profiles[0].limits.max_timeout_sec").value(60))
                .andExpect(jsonPath("$.profiles[0].limits.min_timeout_sec").value(20))
                .andExpect(jsonPath("$.profiles[0].limits.min_memory_mb").value(256))
                .andExpect(jsonPath("$.profiles[0].card_types[0].selectors[0].format").value("dotnet-type-name"))
                .andExpect(jsonPath("$.profiles[0].desktop_toolchain_image").isNotEmpty())
                .andExpect(jsonPath("$.profiles[0].cpus").doesNotExist())
                .andExpect(jsonPath("$.profiles[0].pids").doesNotExist())
                .andExpect(jsonPath("$.profiles[0].active").doesNotExist())
                .andExpect(jsonPath("$.profiles[1].id").value("java21-junit"))
                .andExpect(jsonPath("$.profiles[1].limits.max_timeout_sec").value(120))
                .andExpect(jsonPath("$.profiles[1].limits.min_timeout_sec").value(5))
                .andExpect(jsonPath("$.profiles[1].limits.min_memory_mb").value(256))
                .andExpect(jsonPath("$.profiles[1].card_types[0].selectors[1].field").value("methods"))
                .andExpect(jsonPath("$.profiles[1].desktop_toolchain_image").value(nullValue()))
                .andExpect(jsonPath("$.profiles[1].cpus").doesNotExist())
                .andExpect(jsonPath("$.profiles[1].pids").doesNotExist())
                .andExpect(jsonPath("$.profiles[1].active").doesNotExist());
    }

    @Test
    @DisplayName("Un perfil inactivo insertado no aparece en el listado de perfiles activos")
    void inactiveProfileDoesNotAppearInActiveProfiles() throws Exception {
        jdbcTemplate.update("INSERT INTO grading_profile ("
                + "id, display_name, active, image, desktop_toolchain_image, cpus, pids, "
                + "default_timeout_sec, default_memory_mb, max_timeout_sec, max_memory_mb, "
                + "timeout_options_sec, memory_options_mb, card_types, created_at, updated_at"
                + ") VALUES ("
                + "'inactive-profile', 'Inactive Profile', FALSE, "
                + "'ghcr.io/test/runner@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', "
                + "NULL, 2.00, 512, 60, 512, 60, 512, "
                + "'[60]' FORMAT JSON, '[512]' FORMAT JSON, "
                + "'[{\"id\":\"class\",\"label\":\"Clase\",\"selectors\":[{\"field\":\"classes\",\"label\":\"Clase\",\"format\":\"java-binary-name\",\"min\":1,\"max\":1}]}]' FORMAT JSON, "
                + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");

        mockMvc.perform(get(PROFILES_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "22222222-2222-4222-8222-222222222222")
                        .header("X-User-Roles", "PROFESSOR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles[?(@.id == 'inactive-profile')]").doesNotExist())
                .andExpect(jsonPath("$.profiles[?(@.id == 'java21-junit')]").exists());
    }

    @Test
    @DisplayName("Los perfiles activos se listan ordenados por id")
    void activeProfilesAreOrderedById() throws Exception {
        jdbcTemplate.update("INSERT INTO grading_profile ("
                + "id, display_name, active, image, desktop_toolchain_image, cpus, pids, "
                + "default_timeout_sec, default_memory_mb, max_timeout_sec, max_memory_mb, "
                + "timeout_options_sec, memory_options_mb, card_types, created_at, updated_at"
                + ") VALUES ("
                + "'alpha-profile', 'Alpha Profile', TRUE, "
                + "'ghcr.io/test/runner@sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb', "
                + "NULL, 2.00, 512, 60, 512, 60, 512, "
                + "'[60]' FORMAT JSON, '[512]' FORMAT JSON, "
                + "'[{\"id\":\"class\",\"label\":\"Clase\",\"selectors\":[{\"field\":\"classes\",\"label\":\"Clase\",\"format\":\"java-binary-name\",\"min\":1,\"max\":1}]}]' FORMAT JSON, "
                + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");

        mockMvc.perform(get(PROFILES_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "22222222-2222-4222-8222-222222222222")
                        .header("X-User-Roles", "PROFESSOR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles[0].id").value("alpha-profile"))
                .andExpect(jsonPath("$.profiles[1].id").value("dotnet10-mstest"))
                .andExpect(jsonPath("$.profiles[2].id").value("java21-junit"));
    }

    @Test
    @DisplayName("Catálogo vacío retorna profiles como lista vacía")
    void emptyCatalogReturnsEmptyProfilesArray() throws Exception {
        jdbcTemplate.update("DELETE FROM grading_profile");

        mockMvc.perform(get(PROFILES_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "22222222-2222-4222-8222-222222222222")
                        .header("X-User-Roles", "PROFESSOR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles").isArray())
                .andExpect(jsonPath("$.profiles").isEmpty());
    }
}
