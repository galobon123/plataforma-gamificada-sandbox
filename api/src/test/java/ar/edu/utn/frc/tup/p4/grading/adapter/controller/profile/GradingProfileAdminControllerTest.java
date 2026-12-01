package ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import ar.edu.utn.frc.tup.p4.authz.OrganizationRequestFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration tests for {@link GradingProfileAdminController} against H2 with Spring Security.
 */
@SpringBootTest
@ActiveProfiles("test")
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
class GradingProfileAdminControllerTest {

    private static final String ADMIN_PATH = "/api/sandbox/admin/grading/profiles";

    private static final String VALID_IMAGE =
            "ghcr.io/test/runner@sha256:1111111111111111111111111111111111111111111111111111111111111111";

    private static final String VALID_CREATE_BODY = """
            {
              "id": "new-admin-profile",
              "display_name": "New Admin Profile",
              "image": "%s",
              "desktop_toolchain_image": null,
              "cpus": 1.50,
              "pids": 128,
              "default_timeout_sec": 30,
              "default_memory_mb": 256,
              "max_timeout_sec": 60,
              "max_memory_mb": 512,
              "timeout_options_sec": [30, 60],
              "memory_options_mb": [256, 512],
              "card_types": [
                {
                  "id": "class",
                  "label": "Clase",
                  "selectors": [
                    {
                      "field": "classes",
                      "label": "Clase",
                      "format": "java-binary-name",
                      "min": 1,
                      "max": 1
                    }
                  ]
                }
              ]
            }
            """.formatted(VALID_IMAGE);

    private static final String VALID_UPDATE_BODY = """
            {
              "display_name": "Updated Display Name",
              "image": "%s",
              "desktop_toolchain_image": null,
              "cpus": 2.00,
              "pids": 256,
              "default_timeout_sec": 60,
              "default_memory_mb": 512,
              "max_timeout_sec": 120,
              "max_memory_mb": 1024,
              "timeout_options_sec": [60, 120],
              "memory_options_mb": [512, 1024],
              "card_types": [
                {
                  "id": "class",
                  "label": "Clase",
                  "selectors": [
                    {
                      "field": "classes",
                      "label": "Clase",
                      "format": "java-binary-name",
                      "min": 1,
                      "max": 1
                    }
                  ]
                }
              ]
            }
            """.formatted(VALID_IMAGE);

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private OrganizationRequestFilter organizationModeRequestFilter;

    @Autowired
    private JdbcTemplate jdbcTemplate;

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
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM grading_profile WHERE id IN ('new-admin-profile', 'test-create-id')");
        jdbcTemplate.update("UPDATE grading_profile SET active = TRUE WHERE id = 'java21-junit'");
    }

    @Test
    @DisplayName("Sin identidad responde 401 UNAUTHENTICATED")
    void requestWithoutIdentityReturns401() throws Exception {
        mockMvc.perform(get(ADMIN_PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @DisplayName("Rol PROFESSOR recibe 403 FORBIDDEN")
    void professorRoleReturns403() throws Exception {
        mockMvc.perform(get(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "22222222-2222-4222-8222-222222222222")
                        .header("X-User-Roles", "PROFESSOR"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("Principal de servicio MS recibe 403 FORBIDDEN")
    void servicePrincipalReturns403() throws Exception {
        mockMvc.perform(get(ADMIN_PATH)
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "worker-1")
                        .header("X-Service-Scopes", "MS,sandbox.executions.use"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("Rol STUDENT recibe 403 FORBIDDEN")
    void studentRoleReturns403() throws Exception {
        mockMvc.perform(get(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "33333333-3333-4333-8333-333333333333")
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("Alta feliz devuelve 201 con Location y el perfil nace inactivo")
    void createProfileSucceedsAndProfileStartsInactive() throws Exception {
        mockMvc.perform(post(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_CREATE_BODY))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString(ADMIN_PATH + "/new-admin-profile")))
                .andExpect(jsonPath("$.id").value("new-admin-profile"))
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.cpus").value(1.50))
                .andExpect(jsonPath("$.pids").value(128))
                .andExpect(jsonPath("$.limits.max_timeout_sec").value(60));
    }

    @Test
    @DisplayName("tool_version es opcional: sin el campo responde null")
    void createProfileWithoutToolVersionReturnsNull() throws Exception {
        mockMvc.perform(post(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_CREATE_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tool_version").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    @DisplayName("Alta y modificacion aceptan tool_version y lo devuelven; activar no lo pierde")
    void toolVersionSurvivesCreateUpdateAndActivation() throws Exception {
        mockMvc.perform(post(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_CREATE_BODY.replace("\"desktop_toolchain_image\": null,",
                                "\"desktop_toolchain_image\": null, \"tool_version\": \"7.10.0\",")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tool_version").value("7.10.0"));

        mockMvc.perform(put(ADMIN_PATH + "/new-admin-profile")
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_UPDATE_BODY.replace("\"desktop_toolchain_image\": null,",
                                "\"desktop_toolchain_image\": null, \"tool_version\": \"7.11.0\",")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tool_version").value("7.11.0"));

        mockMvc.perform(post(ADMIN_PATH + "/new-admin-profile/activate")
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tool_version").value("7.11.0"));
    }

    @Test
    @DisplayName("tool_version en blanco devuelve 400")
    void blankToolVersionReturns400() throws Exception {
        mockMvc.perform(post(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_CREATE_BODY.replace("\"desktop_toolchain_image\": null,",
                                "\"desktop_toolchain_image\": null, \"tool_version\": \" \",")))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Alta con id existente devuelve 409 PROFILE_ALREADY_EXISTS")
    void createProfileWithExistingIdReturns409() throws Exception {
        final String duplicateBody = VALID_CREATE_BODY.replace("new-admin-profile", "java21-junit");
        mockMvc.perform(post(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(duplicateBody))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_PROFILE_ALREADY_EXISTS"));
    }

    @Test
    @DisplayName("Imagen sin digest da 422 PROFILE_INVALID nombrando el campo image")
    void createProfileWithoutDigestReturns422() throws Exception {
        final String body = VALID_CREATE_BODY.replace(VALID_IMAGE, "ghcr.io/test/runner:latest");
        mockMvc.perform(post(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_PROFILE_INVALID"))
                .andExpect(jsonPath("$.params.field").value("image"));
    }

    @Test
    @DisplayName("cpus: 0 da 422 PROFILE_INVALID nombrando el campo cpus")
    void createProfileWithZeroCpusReturns422() throws Exception {
        final String body = VALID_CREATE_BODY.replace("\"cpus\": 1.50", "\"cpus\": 0");
        mockMvc.perform(post(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_PROFILE_INVALID"))
                .andExpect(jsonPath("$.params.field").value("cpus"));
    }

    @Test
    void updateProfileWithNegativeCpusReturns422WithTheExplicitField() throws Exception {
        final String body = VALID_UPDATE_BODY.replace("\"cpus\": 2.00", "\"cpus\": -1");
        mockMvc.perform(put(ADMIN_PATH + "/java21-junit")
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_PROFILE_INVALID"))
                .andExpect(jsonPath("$.params.field").value("cpus"));
    }

    @Test
    void aMissingClassesSelectorNamesTheCardTypesField() throws Exception {
        final String body = VALID_CREATE_BODY.replace("\"field\": \"classes\"", "\"field\": \"methods\"");
        mockMvc.perform(post(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_PROFILE_INVALID"))
                .andExpect(jsonPath("$.params.field").value("card_types"));
    }

    @Test
    void anUnsupportedSelectorFormatNamesTheCardTypesField() throws Exception {
        final String body = VALID_CREATE_BODY.replace("java-binary-name", "unsupported-format");
        mockMvc.perform(post(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_PROFILE_INVALID"))
                .andExpect(jsonPath("$.params.field").value("card_types"));
    }

    @Test
    @DisplayName("Defecto > tope da 422 PROFILE_INVALID nombrando el campo default_timeout_sec")
    void createProfileWithDefaultExceedingMaxReturns422() throws Exception {
        final String body = VALID_CREATE_BODY
                .replace("\"default_timeout_sec\": 30", "\"default_timeout_sec\": 120")
                .replace("\"max_timeout_sec\": 60", "\"max_timeout_sec\": 60");
        mockMvc.perform(post(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_PROFILE_INVALID"))
                .andExpect(jsonPath("$.params.field").value("default_timeout_sec"));
    }

    @Test
    @DisplayName("Opciones desordenadas dan 422 PROFILE_INVALID nombrando el campo timeout_options_sec")
    void createProfileWithUnsortedOptionsReturns422() throws Exception {
        final String body = VALID_CREATE_BODY.replace("[30, 60]", "[60, 30]");
        mockMvc.perform(post(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_PROFILE_INVALID"))
                .andExpect(jsonPath("$.params.field").value("timeout_options_sec"));
    }

    @Test
    @DisplayName("Clave desconocida en el POST da 400 BAD_REQUEST")
    void createProfileWithUnknownKeyReturns400() throws Exception {
        final String body = VALID_CREATE_BODY.replace("\"pids\": 128,", "\"pids\": 128, \"unknown_prop\": true,");
        mockMvc.perform(post(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    @Test
    @DisplayName("id en el PUT da 400 BAD_REQUEST por unknown key")
    void putWithIdReturns400() throws Exception {
        final String body = VALID_UPDATE_BODY.replace("\"display_name\"", "\"id\": \"ignored\", \"display_name\"");
        mockMvc.perform(put(ADMIN_PATH + "/java21-junit")
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    @Test
    @DisplayName("PUT feliz devuelve el perfil nuevo manteniendo id y active")
    void putSucceedsAndReturnsUpdatedProfile() throws Exception {
        // A profile of its own, so the shared seed is never modified.
        mockMvc.perform(post(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_CREATE_BODY))
                .andExpect(status().isCreated());

        mockMvc.perform(put(ADMIN_PATH + "/new-admin-profile")
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_UPDATE_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("new-admin-profile"))
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.display_name").value("Updated Display Name"))
                .andExpect(jsonPath("$.cpus").value(2.00))
                .andExpect(jsonPath("$.pids").value(256));
    }

    @Test
    @DisplayName("Id inexistente en GET devuelve 404 PROFILE_NOT_FOUND")
    void getByIdWithNonExistentIdReturns404() throws Exception {
        mockMvc.perform(get(ADMIN_PATH + "/non-existent")
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SANDBOX_PROFILE_NOT_FOUND"));
    }

    @Test
    @DisplayName("GET lista todos los perfiles, activos e inactivos, ordenados por id")
    void listAllProfilesReturnsActiveAndInactive() throws Exception {
        mockMvc.perform(post(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_CREATE_BODY))
                .andExpect(status().isCreated());

        mockMvc.perform(get(ADMIN_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles", hasSize(5)))
                .andExpect(jsonPath("$.profiles[0].id").value("dotnet10-mstest"))
                .andExpect(jsonPath("$.profiles[0].active").value(true))
                .andExpect(jsonPath("$.profiles[1].id").value("java21-junit"))
                .andExpect(jsonPath("$.profiles[1].active").value(true))
                .andExpect(jsonPath("$.profiles[2].id").value("java21-spring"))
                .andExpect(jsonPath("$.profiles[2].active").value(true))
                .andExpect(jsonPath("$.profiles[3].id").value("new-admin-profile"))
                .andExpect(jsonPath("$.profiles[3].active").value(false))
                .andExpect(jsonPath("$.profiles[4].id").value("node22-vitest"))
                .andExpect(jsonPath("$.profiles[4].active").value(true));
    }

    @Test
    @DisplayName("activate y deactivate son idempotentes y devuelven 200 con el perfil")
    void activateAndDeactivateAreIdempotent() throws Exception {
        mockMvc.perform(post(ADMIN_PATH + "/java21-junit/deactivate")
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("java21-junit"))
                .andExpect(jsonPath("$.active").value(false));

        mockMvc.perform(post(ADMIN_PATH + "/java21-junit/deactivate")
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));

        mockMvc.perform(post(ADMIN_PATH + "/java21-junit/activate")
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true));

        mockMvc.perform(post(ADMIN_PATH + "/java21-junit/activate")
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true));
    }

    private static final String SPRING_LIKE_MINIMUMS =
            "\"desktop_toolchain_image\": null, \"min_timeout_sec\": 30, \"min_memory_mb\": 320,";

    private org.springframework.test.web.servlet.ResultActions createAsAdmin(final String body) throws Exception {
        return mockMvc.perform(post(ADMIN_PATH)
                .header("X-Principal-Type", "user")
                .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                .header("X-User-Roles", "ADMIN")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private org.springframework.test.web.servlet.ResultActions updateAsAdmin(final String body) throws Exception {
        return mockMvc.perform(put(ADMIN_PATH + "/new-admin-profile")
                .header("X-Principal-Type", "user")
                .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                .header("X-User-Roles", "ADMIN")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    @Test
    @DisplayName("Alta sin minimos deja los pisos globales y los devuelve en limits")
    void createWithoutMinimumsReturnsTheGlobalFloors() throws Exception {
        createAsAdmin(VALID_CREATE_BODY)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.limits.min_timeout_sec").value(1))
                .andExpect(jsonPath("$.limits.min_memory_mb").value(256));
    }

    @Test
    @DisplayName("Alta con min_timeout_sec y min_memory_mb los guarda y los devuelve en limits")
    void createWithMinimumsReturnsThem() throws Exception {
        createAsAdmin(VALID_CREATE_BODY
                .replace("\"desktop_toolchain_image\": null,", SPRING_LIKE_MINIMUMS)
                .replace("\"memory_options_mb\": [256, 512]", "\"memory_options_mb\": [320, 512]")
                .replace("\"default_memory_mb\": 256", "\"default_memory_mb\": 320"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.limits.min_timeout_sec").value(30))
                .andExpect(jsonPath("$.limits.min_memory_mb").value(320))
                .andExpect(jsonPath("$.limits.memory_options_mb[0]").value(320));
        mockMvc.perform(get(ADMIN_PATH + "/new-admin-profile")
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "44444444-4444-4444-8444-444444444444")
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.limits.min_timeout_sec").value(30))
                .andExpect(jsonPath("$.limits.min_memory_mb").value(320));
    }

    @Test
    @DisplayName("Una opcion de memoria por debajo del minimo da 422 PROFILE_INVALID nombrando memory_options_mb")
    void createWithAnOptionBelowTheMinimumReturns422() throws Exception {
        createAsAdmin(VALID_CREATE_BODY.replace("\"desktop_toolchain_image\": null,", SPRING_LIKE_MINIMUMS)
                .replace("\"default_memory_mb\": 256", "\"default_memory_mb\": 512"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SANDBOX_PROFILE_INVALID"))
                .andExpect(jsonPath("$.params.field").value("memory_options_mb"));
    }

    @Test
    @DisplayName("Modificar sin enviar minimos conserva los guardados")
    void updateWithoutMinimumsKeepsTheStoredOnes() throws Exception {
        createAsAdmin(VALID_CREATE_BODY
                .replace("\"desktop_toolchain_image\": null,", "\"desktop_toolchain_image\": null, "
                        + "\"min_timeout_sec\": 30,"))
                .andExpect(status().isCreated());

        updateAsAdmin(VALID_UPDATE_BODY)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.limits.min_timeout_sec").value(30))
                .andExpect(jsonPath("$.limits.min_memory_mb").value(256));
    }

    @Test
    @DisplayName("Modificar con minimos los reemplaza y rechaza un minimo por encima del default")
    void updateWithMinimumsReplacesThemAndRejectsOneAboveTheDefault() throws Exception {
        createAsAdmin(VALID_CREATE_BODY).andExpect(status().isCreated());

        updateAsAdmin(VALID_UPDATE_BODY.replace("\"desktop_toolchain_image\": null,",
                "\"desktop_toolchain_image\": null, \"min_timeout_sec\": 60, \"min_memory_mb\": 512,"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.limits.min_timeout_sec").value(60))
                .andExpect(jsonPath("$.limits.min_memory_mb").value(512));

        updateAsAdmin(VALID_UPDATE_BODY.replace("\"desktop_toolchain_image\": null,",
                "\"desktop_toolchain_image\": null, \"min_timeout_sec\": 61,"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SANDBOX_PROFILE_INVALID"))
                .andExpect(jsonPath("$.params.field").value("min_timeout_sec"));
    }
}
