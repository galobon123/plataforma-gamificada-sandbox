package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.PipelineTargetJpaRepository;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Acceptance tests against real PostgreSQL verifying the single-default
 * invariant and default protection rules (HU-10.1-T5).
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PipelineTargetDefaultInvariantIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String BASE_PATH =
            "/api/sandbox/admin/pipeline-targets";
    private static final String HDR_PRINCIPAL_TYPE = "X-Principal-Type";
    private static final String HDR_USER_ID = "X-User-Id";
    private static final String HDR_USER_ROLES = "X-User-Roles";
    private static final String PRINCIPAL_USER = "user";
    private static final String ADMIN_USER_ID = "22222222-2222-4222-8222-222222222222";
    private static final String ROLE_ADMIN = "ADMIN";
    private static final String JSON_CODE = "$.code";
    private static final String DEFAULT_PROTECTED_CODE =
            "SANDBOX_PIPELINE_TARGET_DEFAULT_PROTECTED";
    private static final String COUNT_DEFAULT_SQL =
            "SELECT count(*) FROM pipeline_target WHERE is_default = true";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private PipelineTargetJpaRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;
    private long seedId;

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
        jdbcTemplate.update(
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
        seedId = repository.findAllByOrderByIdAsc().getFirst().getId();
    }

    @Test
    @DisplayName("Sequential default promotions keep count(is_default)=1, protect current default and allow deleting former default")
    void sequentialDefaultPromotionsAndDefaultProtection() throws Exception {
        final long idA = createActiveTarget("Actions Target A");
        final long idB = createActiveTarget("Actions Target B");

        assertThat(countDefaults()).isEqualTo(1);

        mockMvc.perform(post(BASE_PATH + "/" + idA + "/default")
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.is_default").value(true));
        assertThat(countDefaults()).isEqualTo(1);

        mockMvc.perform(post(BASE_PATH + "/" + idB + "/default")
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.is_default").value(true));
        assertThat(countDefaults()).isEqualTo(1);

        final String deactivateDefaultBody = """
                {
                  "name": "Actions Target B",
                  "repo": "usuario-demo/tpi-grading-pipeline",
                  "workflow": "grade.yml",
                  "ref": "main",
                  "base_url": null,
                  "credential_ref": "env:GITHUB_ACTIONS_TOKEN",
                  "oidc_repository_id": null,
                  "oidc_repository_owner_id": null,
                  "active": false
                }
                """;
        mockMvc.perform(put(BASE_PATH + "/" + idB)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(deactivateDefaultBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath(JSON_CODE).value(DEFAULT_PROTECTED_CODE));

        mockMvc.perform(delete(BASE_PATH + "/" + idB)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN))
                .andExpect(status().isConflict())
                .andExpect(jsonPath(JSON_CODE).value(DEFAULT_PROTECTED_CODE));

        mockMvc.perform(delete(BASE_PATH + "/" + seedId)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN))
                .andExpect(status().isNoContent());
        assertThat(countDefaults()).isEqualTo(1);
    }

    @Test
    @DisplayName("Two concurrent threads marking different targets as default end in 200/409 and never leave 0 or 2 defaults")
    void concurrentDefaultPromotionsNeverBreakSingleDefaultInvariant()
            throws Exception {
        final long idA = createActiveTarget("Concurrent Target A");
        final long idB = createActiveTarget("Concurrent Target B");

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 5; round++) {
                assertThat(promoteToDefaultStatus(seedId)).isEqualTo(200);
                final CyclicBarrier barrier = new CyclicBarrier(2);
                final Callable<Integer> promoteA = () -> {
                    barrier.await();
                    return promoteToDefaultStatus(idA);
                };
                final Callable<Integer> promoteB = () -> {
                    barrier.await();
                    return promoteToDefaultStatus(idB);
                };
                final List<Future<Integer>> futures =
                        pool.invokeAll(List.of(promoteA, promoteB));
                final int statusA = futures.get(0).get();
                final int statusB = futures.get(1).get();

                assertThat(statusA).isIn(200, 409);
                assertThat(statusB).isIn(200, 409);
                assertThat(List.of(statusA, statusB)).contains(200);
                assertThat(countDefaults()).isEqualTo(1);
            }
        }
    }

    private long createActiveTarget(final String name) throws Exception {
        final String body = """
                {
                  "name": "%s",
                  "kind": "GITHUB_ACTIONS",
                  "repo": "usuario-demo/tpi-grading-pipeline",
                  "workflow": "grade.yml",
                  "ref": "main",
                  "credential_ref": "env:GITHUB_ACTIONS_TOKEN",
                  "active": true
                }
                """.formatted(name);
        mockMvc.perform(post(BASE_PATH)
                        .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HDR_USER_ID, ADMIN_USER_ID)
                        .header(HDR_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());
        return repository.findByNameIgnoreCase(name).orElseThrow().getId();
    }

    private int promoteToDefaultStatus(final long id) throws Exception {
        final MvcResult result = mockMvc.perform(
                        post(BASE_PATH + "/" + id + "/default")
                                .header(HDR_PRINCIPAL_TYPE, PRINCIPAL_USER)
                                .header(HDR_USER_ID, ADMIN_USER_ID)
                                .header(HDR_USER_ROLES, ROLE_ADMIN))
                .andReturn();
        return result.getResponse().getStatus();
    }

    private int countDefaults() {
        final Integer count = jdbcTemplate.queryForObject(
                COUNT_DEFAULT_SQL, Integer.class);
        return count != null ? count : 0;
    }
}
