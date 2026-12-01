package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.PipelineTargetJpaRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Acceptance tests verifying authorization across all six routes of
 * {@link PipelineTargetAdminController} and custom role configuration
 * via {@code app.security.roles.admin} (HU-10.1-T5).
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PipelineTargetAdminAuthorizationIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String BASE_PATH =
            "/api/sandbox/admin/pipeline-targets";
    private static final String HDR_PRINCIPAL_TYPE = "X-Principal-Type";
    private static final String HDR_USER_ID = "X-User-Id";
    private static final String HDR_USER_ROLES = "X-User-Roles";
    private static final String HDR_ORGANIZATION_ID = "X-Organization-Id";
    private static final String HDR_SERVICE_ID = "X-Service-Id";
    private static final String HDR_SERVICE_SCOPES = "X-Service-Scopes";
    private static final String PRINCIPAL_USER = "user";
    private static final String PRINCIPAL_SERVICE = "service";
    private static final String USER_ID = "11111111-1111-4111-8111-111111111111";
    private static final String ROLE_ADMIN = "ADMIN";
    private static final String ROLE_PROFESSOR = "PROFESSOR";
    private static final String ROLE_STUDENT = "STUDENT";
    private static final String ROLE_OPERATOR = "OPERATOR";
    private static final String JSON_CODE = "$.code";
    private static final String CODE_UNAUTHENTICATED = "UNAUTHENTICATED";
    private static final String CODE_FORBIDDEN = "FORBIDDEN";

    private static final String CREATE_BODY = """
            {
              "name": "Auth Target New",
              "kind": "GITHUB_ACTIONS",
              "repo": "usuario-demo/tpi-grading-pipeline",
              "workflow": "grade.yml",
              "ref": "main",
              "credential_ref": "env:GITHUB_ACTIONS_TOKEN",
              "active": true
            }
            """;

    private static final String UPDATE_BODY = """
            {
              "name": "Auth Target Updated",
              "repo": "usuario-demo/tpi-grading-pipeline",
              "workflow": "grade.yml",
              "ref": "main",
              "credential_ref": "env:GITHUB_ACTIONS_TOKEN",
              "active": true
            }
            """;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private PipelineTargetJpaRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;
    private long nonDefaultId;

    @DynamicPropertySource
    static void datasourceProperties(
            final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName",
                () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform",
                () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.defer-datasource-initialization",
                () -> "false");
    }

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(
                        this.webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
        resetTargets(jdbcTemplate, repository);
        nonDefaultId = repository.findAllByOrderByIdAsc().get(1).getId();
    }

    @Test
    @DisplayName("All 6 routes return 401 UNAUTHENTICATED without identity headers")
    void allSixRoutesReturn401WithoutIdentityHeaders() throws Exception {
        for (final MockHttpServletRequestBuilder req : sixRouteRequests(
                nonDefaultId)) {
            mockMvc.perform(req)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath(JSON_CODE).value(CODE_UNAUTHENTICATED));
        }
    }

    @Test
    @DisplayName("All 6 routes return 403 FORBIDDEN for PROFESSOR, STUDENT and MS service principal")
    void allSixRoutesReturn403ForUnauthorizedPrincipals() throws Exception {
        for (final String role : List.of(ROLE_PROFESSOR, ROLE_STUDENT)) {
            for (final MockHttpServletRequestBuilder req : sixRouteRequests(
                    nonDefaultId)) {
                mockMvc.perform(req
                                .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                                .header(HDR_USER_ID, USER_ID)
                                .header(HDR_ORGANIZATION_ID,
                                        TestOrganizationIds.ORGANIZATION_ID.toString())
                                .header(HDR_USER_ROLES, role))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath(JSON_CODE).value(CODE_FORBIDDEN));
            }
        }

        for (final MockHttpServletRequestBuilder req : sixRouteRequests(
                nonDefaultId)) {
            mockMvc.perform(req
                            .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_SERVICE)
                            .header(HDR_SERVICE_ID, "worker-service")
                            .header(HDR_ORGANIZATION_ID,
                                    TestOrganizationIds.ORGANIZATION_ID.toString())
                            .header(HDR_SERVICE_SCOPES,
                                    "MS,sandbox.executions.use"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath(JSON_CODE).value(CODE_FORBIDDEN));
        }
    }

    @Test
    @DisplayName("All 6 routes succeed for ADMIN role")
    void allSixRoutesSucceedForAdminRole() throws Exception {
        mockMvc.perform(get(BASE_PATH)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, USER_ID)
                        .header(HDR_ORGANIZATION_ID,
                                TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header(HDR_USER_ROLES, ROLE_ADMIN))
                .andExpect(status().isOk());

        mockMvc.perform(get(BASE_PATH + "/" + nonDefaultId)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, USER_ID)
                        .header(HDR_ORGANIZATION_ID,
                                TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header(HDR_USER_ROLES, ROLE_ADMIN))
                .andExpect(status().isOk());

        mockMvc.perform(post(BASE_PATH)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, USER_ID)
                        .header(HDR_ORGANIZATION_ID,
                                TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header(HDR_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CREATE_BODY))
                .andExpect(status().isCreated());

        mockMvc.perform(put(BASE_PATH + "/" + nonDefaultId)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, USER_ID)
                        .header(HDR_ORGANIZATION_ID,
                                TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header(HDR_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(UPDATE_BODY))
                .andExpect(status().isOk());

        mockMvc.perform(post(BASE_PATH + "/" + nonDefaultId + "/default")
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, USER_ID)
                        .header(HDR_ORGANIZATION_ID,
                                TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header(HDR_USER_ROLES, ROLE_ADMIN))
                .andExpect(status().isOk());

        final long thirdId = repository.findByNameIgnoreCase("Auth Target New")
                .orElseThrow()
                .getId();
        mockMvc.perform(delete(BASE_PATH + "/" + thirdId)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, USER_ID)
                        .header(HDR_ORGANIZATION_ID,
                                TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header(HDR_USER_ROLES, ROLE_ADMIN))
                .andExpect(status().isNoContent());
    }

    static List<MockHttpServletRequestBuilder> sixRouteRequests(
            final long targetId) {
        return List.of(
                get(BASE_PATH),
                get(BASE_PATH + "/" + targetId),
                post(BASE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CREATE_BODY),
                put(BASE_PATH + "/" + targetId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(UPDATE_BODY),
                post(BASE_PATH + "/" + targetId + "/default"),
                delete(BASE_PATH + "/" + targetId));
    }

    static void resetTargets(
            final JdbcTemplate jdbc,
            final PipelineTargetJpaRepository repo) {
        repo.deleteAll();
        jdbc.update(
                "INSERT INTO pipeline_target ("
                        + "name, kind, repo, workflow, ref, credential_ref, "
                        + "active, is_default) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                "GitHub Actions (default)",
                "GITHUB_ACTIONS",
                "usuario-demo/tpi-grading-pipeline",
                "grade.yml",
                "main",
                "env:GITHUB_ACTIONS_TOKEN",
                true,
                true);
        jdbc.update(
                "INSERT INTO pipeline_target ("
                        + "name, kind, repo, workflow, ref, credential_ref, "
                        + "active, is_default) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                "Secondary Actions Target",
                "GITHUB_ACTIONS",
                "2026-P4-BE/tpi-grading-pipeline",
                "grade.yml",
                "main",
                "env:GITHUB_ACTIONS_TOKEN",
                true,
                false);
    }

    /**
     * Verifies that overriding {@code app.security.roles.admin=OPERATOR}
     * denies {@code ADMIN} (403) and authorizes {@code OPERATOR} (200).
     */
    @Nested
    @SpringBootTest
    @ActiveProfiles("test")
    @TestPropertySource(properties = {
            "app.security.roles.admin=OPERATOR"
    })
    class CustomAdminRolePropertyTest {

        @Autowired
        private WebApplicationContext nestedContext;

        @Test
        @DisplayName("With app.security.roles.admin=OPERATOR, ADMIN receives 403 and OPERATOR receives 200")
        void customConfiguredAdminRoleOverridesDefaultAdmin() throws Exception {
            final MockMvc nestedMvc = MockMvcBuilders.webAppContextSetup(
                            this.nestedContext)
                    .apply(SecurityMockMvcConfigurers.springSecurity())
                    .build();

            nestedMvc.perform(get(BASE_PATH)
                            .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                            .header(HDR_USER_ID, USER_ID)
                            .header(HDR_ORGANIZATION_ID,
                                    TestOrganizationIds.ORGANIZATION_ID.toString())
                            .header(HDR_USER_ROLES, ROLE_ADMIN))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath(JSON_CODE).value(CODE_FORBIDDEN));

            nestedMvc.perform(get(BASE_PATH)
                            .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                            .header(HDR_USER_ID, USER_ID)
                            .header(HDR_ORGANIZATION_ID,
                                    TestOrganizationIds.ORGANIZATION_ID.toString())
                            .header(HDR_USER_ROLES, ROLE_OPERATOR))
                    .andExpect(status().isOk());
        }
    }
}
