package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import ar.edu.utn.frc.tup.p4.authz.OrganizationRequestFilter;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.PipelineTargetJpaRepository;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * MVC integration tests for {@link PipelineTargetAdminController} (HU-10.1-T2).
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "GITHUB_ACTIONS_ORG_TOKEN=org-secret-token-value",
        "JENKINS_CI_TOKEN=bot:jenkins-secret-token",
        "app.jenkins.allowed-hosts=ci.example.org"
})
class PipelineTargetAdminControllerTest {

    private static final String BASE_PATH =
            "/api/sandbox/admin/pipeline-targets";
    private static final String HDR_PRINCIPAL_TYPE = "X-Principal-Type";
    private static final String HDR_USER_ID = "X-User-Id";
    private static final String HDR_USER_ROLES = "X-User-Roles";
    private static final String PRINCIPAL_USER = "user";
    private static final String ADMIN_USER_ID = "44444444-4444-4444-8444-444444444444";
    private static final String ROLE_ADMIN = "ADMIN";
    private static final String JSON_CODE = "$.code";
    private static final String JSON_IS_DEFAULT = "$.is_default";
    private static final String JSON_CREDENTIAL_REF = "$.credential_ref";
    private static final String JSON_CREDENTIAL_CONFIGURED =
            "$.credential_configured";

    private static final String VALID_CREATE_BODY = """
            {
              "name": "GitHub Actions (organización)",
              "kind": "GITHUB_ACTIONS",
              "repo": "usuario-demo/tpi-grading-pipeline",
              "workflow": "grade.yml",
              "ref": "main",
              "base_url": null,
              "credential_ref": "env:GITHUB_ACTIONS_ORG_TOKEN",
              "oidc_repository_id": "88888888",
              "oidc_repository_owner_id": "99999999",
              "active": true
            }
            """;

    private static final String GITHUB_ACTIONS_UPDATE_WITHOUT_REPO_BODY = """
            {"name": "GitHub Actions (org)", "workflow": "grade.yml", "ref": "main",
             "base_url": null, "credential_ref": "env:GITHUB_ACTIONS_ORG_TOKEN", "active": true}
            """;

    private static final String GITHUB_ACTIONS_WITHOUT_REPO_BODY = """
            {
              "name": "GitHub Actions (sin repo)",
              "kind": "GITHUB_ACTIONS",
              "workflow": "grade.yml",
              "ref": "main",
              "base_url": null,
              "credential_ref": "env:GITHUB_ACTIONS_ORG_TOKEN",
              "active": true
            }
            """;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private OrganizationRequestFilter organizationModeRequestFilter;

    @Autowired
    private PipelineTargetJpaRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;
    private long seedId;

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(
                        this.webApplicationContext)
                .addFilters(organizationModeRequestFilter)
                .defaultRequest(get("/").header("X-Organization-Id",
                        TestOrganizationIds.ORGANIZATION_ID.toString()))
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
        repository.deleteAll();
        final Instant now = Instant.now();
        jdbcTemplate.update(
                "INSERT INTO pipeline_target ("
                        + "name, kind, repo, workflow, ref, credential_ref, "
                        + "active, is_default, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                "GitHub Actions (default)",
                "GITHUB_ACTIONS",
                "usuario-demo/tpi-grading-pipeline",
                "grade.yml",
                "main",
                "env:GITHUB_ACTIONS_TOKEN",
                true,
                true,
                now,
                now);
        seedId = repository.findAllByOrderByIdAsc().getFirst().getId();
    }

    @AfterEach
    void tearDown() {
        repository.deleteAll();
    }

    private static String jenkinsBody(final String url, final String repoField) {
        return """
                {"name": "Jenkins CI", "kind": "JENKINS", %s "workflow": "folder/grade",
                 "base_url": "%s", "credential_ref": "env:JENKINS_CI_TOKEN", "active": true}
                """.formatted(repoField, url);
    }

    private static String githubCreateBody(final String repo) {
        return """
                {"name": "GitHub Actions (org)", "kind": "GITHUB_ACTIONS", "repo": "%s",
                 "workflow": "grade.yml", "ref": "main", "base_url": null,
                 "credential_ref": "env:GITHUB_ACTIONS_ORG_TOKEN", "active": true}
                """.formatted(repo);
    }

    private static String githubUpdateBody(final String repo) {
        return """
                {"name": "GitHub Actions (org)", "repo": "%s", "workflow": "grade.yml",
                 "ref": "main", "base_url": null, "credential_ref": "env:GITHUB_ACTIONS_ORG_TOKEN",
                 "active": true}
                """.formatted(repo);
    }

    @Test
    @DisplayName("POST rejects a GITHUB_ACTIONS target without repo with 422 naming field repo")
    void rejectsGitHubActionsWithoutRepo() throws Exception {
        mockMvc.perform(post(BASE_PATH)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(GITHUB_ACTIONS_WITHOUT_REPO_BODY))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath(JSON_CODE).value("SANDBOX_PIPELINE_TARGET_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("repo"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_REQUIRED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"owner/..", "../repo"})
    @DisplayName("POST rejects a target whose repo carries traversal segments with 400")
    void rejectsTraversalRepoOnCreate(final String repo) throws Exception {
        mockMvc.perform(post(BASE_PATH)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(githubCreateBody(repo)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(JSON_CODE).value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("repo"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_INVALID_FORMAT"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"owner/..", "../repo"})
    @DisplayName("PUT rejects a target whose repo carries traversal segments with 400")
    void rejectsTraversalRepoOnUpdate(final String repo) throws Exception {
        mockMvc.perform(put(BASE_PATH + "/" + seedId)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(githubUpdateBody(repo)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(JSON_CODE).value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("repo"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_INVALID_FORMAT"));
    }

    @Test
    @DisplayName("PUT rejects a GITHUB_ACTIONS target without repo with 422 naming field repo")
    void rejectsGitHubActionsWithoutRepoOnUpdate() throws Exception {
        mockMvc.perform(put(BASE_PATH + "/" + seedId)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(GITHUB_ACTIONS_UPDATE_WITHOUT_REPO_BODY))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath(JSON_CODE).value("SANDBOX_PIPELINE_TARGET_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("repo"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_REQUIRED"));
    }

    @Test
    @DisplayName("POST rejects a GITHUB_ACTIONS target outside the trusted OIDC repository with 422 and stores nothing")
    void rejectsGitHubActionsTargetOutsideTrustedRepository() throws Exception {
        mockMvc.perform(post(BASE_PATH)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(githubCreateBody("2026-P4-BE/tpi-grading-pipeline")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath(JSON_CODE).value("SANDBOX_PIPELINE_TARGET_INVALID"))
                .andExpect(jsonPath("$.detail")
                        .value("GitHub Actions repo does not match the trusted OIDC repository"));
        assertThat(repository.findAllByOrderByIdAsc()).hasSize(1);
    }

    @Test
    @DisplayName("PUT rejects moving a GITHUB_ACTIONS target outside the trusted OIDC repository with 422")
    void rejectsGitHubActionsUpdateOutsideTrustedRepository() throws Exception {
        mockMvc.perform(put(BASE_PATH + "/" + seedId)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(githubUpdateBody("2026-P4-BE/tpi-grading-pipeline")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath(JSON_CODE).value("SANDBOX_PIPELINE_TARGET_INVALID"))
                .andExpect(jsonPath("$.detail")
                        .value("GitHub Actions repo does not match the trusted OIDC repository"));
        assertThat(repository.findById(seedId).orElseThrow().getRepo())
                .isEqualTo("usuario-demo/tpi-grading-pipeline");
    }

    @Test
    @DisplayName("POST registers a JENKINS target without repo and never returns the secret")
    void createsJenkinsTargetWithoutRepo() throws Exception {
        final MvcResult result = mockMvc.perform(post(BASE_PATH)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jenkinsBody("https://ci.example.org", "")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.kind").value("JENKINS"))
                .andExpect(jsonPath("$.ref").value("-"))
                .andExpect(jsonPath("$.base_url").value("https://ci.example.org"))
                .andExpect(jsonPath(JSON_CREDENTIAL_CONFIGURED).value(true))
                .andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain("jenkins-secret-token");
    }

    @Test
    @DisplayName("POST rejects a JENKINS target with a foreign host or another repo with 422 and field errors")
    void rejectsInvalidJenkinsTarget() throws Exception {
        mockMvc.perform(post(BASE_PATH)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jenkinsBody("https://evil.example.com", "\"repo\": \"org/other\",")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath(JSON_CODE).value("SANDBOX_PIPELINE_TARGET_INVALID"))
                .andExpect(jsonPath("$.params.errors[0].code").value("JENKINS_HOST_NOT_ALLOWED"))
                .andExpect(jsonPath("$.params.errors[1].code").value("JENKINS_REPO_NOT_ALLOWED"));
    }

    @Test
    @DisplayName("POST creates a non-default target returning 201 with Location and snake_case wire fields")
    void createReturns201WithLocationAndSnakeCaseFields() throws Exception {
        final MvcResult result = mockMvc.perform(post(BASE_PATH)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_CREATE_BODY))
                .andExpect(status().isCreated())
                .andExpect(header().string(
                        "Location", containsString(BASE_PATH + "/")))
                .andExpect(jsonPath("$.name")
                        .value("GitHub Actions (organización)"))
                .andExpect(jsonPath("$.kind").value("GITHUB_ACTIONS"))
                .andExpect(jsonPath(JSON_IS_DEFAULT).value(false))
                .andExpect(jsonPath(JSON_CREDENTIAL_REF)
                        .value("env:GITHUB_ACTIONS_ORG_TOKEN"))
                .andExpect(jsonPath(JSON_CREDENTIAL_CONFIGURED).value(true))
                .andExpect(jsonPath("$.oidc_repository_id")
                        .value("88888888"))
                .andExpect(jsonPath("$.oidc_repository_owner_id")
                        .value("99999999"))
                .andExpect(jsonPath("$.created_at").isNotEmpty())
                .andExpect(jsonPath("$.updated_at").isNotEmpty())
                .andReturn();

        assertThat(result.getResponse().getContentAsString())
                .doesNotContain("org-secret-token-value");
    }

    @Test
    @DisplayName("POST rejects unknown token field and invalid credential_ref ghp_abc123 with 400 without echoing secret")
    void createRejectsUnknownTokenFieldAndRawCredentialWithoutEchoingSecret()
            throws Exception {
        final String unknownFieldBody = """
                {
                  "name": "Target con campo desconocido",
                  "kind": "GITHUB_ACTIONS",
                  "repo": "2026-P4-BE/tpi-grading-pipeline",
                  "workflow": "grade.yml",
                  "credential_ref": "env:GITHUB_ACTIONS_ORG_TOKEN",
                  "token": "ghp_abc123"
                }
                """;
        final MvcResult unknownResult = mockMvc.perform(post(BASE_PATH)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(unknownFieldBody))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(
                        MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(JSON_CODE).value("BAD_REQUEST"))
                .andReturn();
        assertThat(unknownResult.getResponse().getContentAsString())
                .doesNotContain("ghp_abc123");

        final String rawTokenRefBody = """
                {
                  "name": "Target con token pegado",
                  "kind": "GITHUB_ACTIONS",
                  "repo": "2026-P4-BE/tpi-grading-pipeline",
                  "workflow": "grade.yml",
                  "credential_ref": "ghp_abc123"
                }
                """;
        final MvcResult validationResult = mockMvc.perform(post(BASE_PATH)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawTokenRefBody))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(
                        MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(JSON_CODE).value("VALIDATION_ERROR"))
                .andReturn();
        assertThat(validationResult.getResponse().getContentAsString())
                .doesNotContain("ghp_abc123");
        assertThat(repository.findAllByOrderByIdAsc()).hasSize(1);
    }

    @Test
    @DisplayName("GET, GET /{id}, PUT /{id}, POST /{id}/default and DELETE /{id} work end to end")
    void fullCrudAndDefaultPromotionFlow() throws Exception {
        mockMvc.perform(post(BASE_PATH)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_CREATE_BODY))
                .andExpect(status().isCreated());

        final long secondId = repository.findAllByOrderByIdAsc()
                .get(1).getId();

        mockMvc.perform(get(BASE_PATH)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].id").value(seedId))
                .andExpect(jsonPath("$.items[1].id").value(secondId));

        final String updateBody = """
                {
                  "name": "GitHub Actions (org actualizado)",
                  "repo": "usuario-demo/tpi-grading-pipeline",
                  "workflow": "grade.yml",
                  "ref": "main",
                  "base_url": null,
                  "credential_ref": "env:GITHUB_ACTIONS_ORG_TOKEN",
                  "oidc_repository_id": "88888888",
                  "oidc_repository_owner_id": "99999999",
                  "active": true
                }
                """;
        mockMvc.perform(put(BASE_PATH + "/" + secondId)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name")
                        .value("GitHub Actions (org actualizado)"))
                .andExpect(jsonPath("$.workflow").value("grade.yml"))
                .andExpect(jsonPath("$.ref").value("main"));

        mockMvc.perform(post(BASE_PATH + "/" + secondId + "/default")
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath(JSON_IS_DEFAULT).value(true));

        mockMvc.perform(delete(BASE_PATH + "/" + seedId)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN))
                .andExpect(status().isNoContent());

        mockMvc.perform(get(BASE_PATH + "/" + seedId)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath(JSON_CODE)
                        .value("SANDBOX_PIPELINE_TARGET_NOT_FOUND"));
    }
}
