package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.PipelineTargetEntity;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.PipelineTargetJpaRepository;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Acceptance tests verifying that resolved credential secrets are never
 * stored, returned in HTTP responses, or written to logs (HU-10.1-T5).
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "PIPELINE_TARGET_TEST_SECRET=super-secret-value"
})
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PipelineTargetNeverExposesCredentialIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String BASE_PATH =
            "/api/sandbox/admin/pipeline-targets";
    private static final String HDR_PRINCIPAL_TYPE = "X-Principal-Type";
    private static final String HDR_USER_ID = "X-User-Id";
    private static final String HDR_USER_ROLES = "X-User-Roles";
    private static final String HDR_ORGANIZATION_ID = "X-Organization-Id";
    private static final String PRINCIPAL_USER = "user";
    private static final String ADMIN_USER_ID = "11111111-1111-4111-8111-111111111112";
    private static final String ROLE_ADMIN = "ADMIN";
    private static final String SECRET_VALUE = "super-secret-value";
    private static final List<String> FORBIDDEN_FIELD_TOKENS =
            List.of("token", "secret", "password", "value");

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private PipelineTargetJpaRepository repository;

    private MockMvc mockMvc;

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
        repository.deleteAll();
    }

    @Test
    @DisplayName("POST, GET, GET /{id}, PUT and application logs never expose the resolved credential secret")
    void responsesAndLogsNeverContainResolvedSecret(
            final CapturedOutput output) throws Exception {
        final String createBody = """
                {
                  "name": "Target con secreto configurado",
                  "kind": "GITHUB_ACTIONS",
                  "repo": "usuario-demo/tpi-grading-pipeline",
                  "workflow": "grade.yml",
                  "ref": "main",
                  "credential_ref": "env:PIPELINE_TARGET_TEST_SECRET",
                  "active": true
                }
                """;
        final MvcResult postResult = mockMvc.perform(post(BASE_PATH)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_ORGANIZATION_ID,
                                TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header(HDR_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.credential_ref")
                        .value("env:PIPELINE_TARGET_TEST_SECRET"))
                .andExpect(jsonPath("$.credential_configured").value(true))
                .andReturn();
        assertThat(postResult.getResponse().getContentAsString())
                .doesNotContain(SECRET_VALUE);

        final long createdId = repository.findAllByOrderByIdAsc()
                .getFirst().getId();

        final MvcResult listResult = mockMvc.perform(get(BASE_PATH)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_ORGANIZATION_ID,
                                TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header(HDR_USER_ROLES, ROLE_ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].credential_configured")
                        .value(true))
                .andReturn();
        assertThat(listResult.getResponse().getContentAsString())
                .doesNotContain(SECRET_VALUE);

        final MvcResult getResult = mockMvc.perform(
                        get(BASE_PATH + "/" + createdId)
                                .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                                .header(HDR_USER_ID, ADMIN_USER_ID)
                                .header(HDR_ORGANIZATION_ID,
                                        TestOrganizationIds.ORGANIZATION_ID.toString())
                                .header(HDR_USER_ROLES, ROLE_ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.credential_configured").value(true))
                .andReturn();
        assertThat(getResult.getResponse().getContentAsString())
                .doesNotContain(SECRET_VALUE);

        final String updateBody = """
                {
                  "name": "Target con secreto actualizado",
                  "repo": "usuario-demo/tpi-grading-pipeline",
                  "workflow": "grade.yml",
                  "ref": "main",
                  "credential_ref": "env:PIPELINE_TARGET_TEST_SECRET",
                  "active": true
                }
                """;
        final MvcResult putResult = mockMvc.perform(
                        put(BASE_PATH + "/" + createdId)
                                .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                                .header(HDR_USER_ID, ADMIN_USER_ID)
                                .header(HDR_ORGANIZATION_ID,
                                        TestOrganizationIds.ORGANIZATION_ID.toString())
                                .header(HDR_USER_ROLES, ROLE_ADMIN)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(updateBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.credential_configured").value(true))
                .andReturn();
        assertThat(putResult.getResponse().getContentAsString())
                .doesNotContain(SECRET_VALUE);

        assertThat(output.getAll()).doesNotContain(SECRET_VALUE);
    }

    @Test
    @DisplayName("PipelineTargetEntity, PipelineTarget and PipelineTargetResponse have no field named token, secret, password or value")
    void domainEntityAndResponseClassesHaveNoSecretBearingFieldNames() {
        for (final Class<?> type : List.of(
                PipelineTargetEntity.class,
                PipelineTarget.class,
                PipelineTargetResponse.class)) {
            final List<String> fieldNames = Arrays.stream(
                            type.getDeclaredFields())
                    .filter(f -> !Modifier.isStatic(f.getModifiers()))
                    .map(Field::getName)
                    .map(name -> name.toLowerCase(Locale.ROOT))
                    .toList();
            for (final String fieldName : fieldNames) {
                for (final String forbidden : FORBIDDEN_FIELD_TOKENS) {
                    assertThat(fieldName)
                            .as("%s.%s must not contain '%s'",
                                    type.getSimpleName(), fieldName, forbidden)
                            .doesNotContain(forbidden);
                }
            }
        }
    }
}
