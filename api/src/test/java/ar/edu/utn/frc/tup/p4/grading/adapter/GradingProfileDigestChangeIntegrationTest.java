package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.executions.domain.port.GradingJobRegistry;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingYamlParser;
import ar.edu.utn.frc.tup.p4.grading.domain.config.InvalidGradingConfigurationException;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfileTestFixtures;
import ar.edu.utn.frc.tup.p4.grading.usecase.BuildGradingManifest;
import ar.edu.utn.frc.tup.p4.grading.usecase.ClaimGradingJob;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HU-8.2-T3 against real PostgreSQL: proves that an admin PUT updates the
 * runner image of subsequent and unclaimed jobs in the same Spring context.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GradingProfileDigestChangeIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String ADMIN_USER_ID = "11111111-1111-4111-8111-111111111114";
    private static final String PROFESSOR_USER_ID = "11111111-1111-4111-8111-111111111115";

    /** Seed profile identifier exercised by the integration tests. */
    private static final String PROFILE_ID = "java21-junit";

    /** Admin endpoint path for the java21-junit profile. */
    private static final String PROFILE_ADMIN_PATH =
            "/api/sandbox/admin/grading/profiles/" + PROFILE_ID;

    /** Admin endpoint path to deactivate the java21-junit profile. */
    private static final String PROFILE_DEACTIVATE_PATH =
            PROFILE_ADMIN_PATH + "/deactivate";

    /** Executions submission endpoint path. */
    private static final String EXECUTIONS_ENDPOINT = "/api/sandbox/executions";

    /** Gateway header carrying the principal type. */
    private static final String HEADER_PRINCIPAL_TYPE = "X-Principal-Type";

    /** Gateway principal type value for human users. */
    private static final String PRINCIPAL_USER = "user";

    /** Gateway header carrying the authenticated user identifier. */
    private static final String HEADER_USER_ID = "X-User-Id";

    /** Gateway header carrying the user role list. */
    private static final String HEADER_USER_ROLES = "X-User-Roles";

    /** Gateway header carrying the active organization. */
    private static final String HEADER_ORGANIZATION_ID = "X-Organization-Id";

    /** Role value for administrators. */
    private static final String ROLE_ADMIN = "ADMIN";

    /** Role value for professors. */
    private static final String ROLE_PROFESSOR = "PROFESSOR";

    /** JSONPath expression for the RFC 9457 error code property. */
    private static final String JSON_CODE = "$.code";

    /** Commit SHA fixture of 40 hex characters. */
    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    /** Replacement runner image pinned to digest B. */
    private static final String DIGEST_B =
            "ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:"
                    + "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

    /** Stored grading_config JSON without an image field for java21-junit. */
    private static final String CONFIG_WITHOUT_IMAGE =
            "{\"schemaVersion\":1,\"profile\":\"java21-junit\","
                    + "\"limits\":{\"timeoutSec\":60},"
                    + "\"suites\":[{\"id\":\"basicos\",\"name\":\"Basicos\",\"points\":100,"
                    + "\"select\":{\"classes\":[\"ej4.BasicTest\"]},\"scoring\":\"proportional\"}]}";

    /** Valid grading.yml payload referencing the java21-junit profile. */
    private static final String VALID_YML = """
            schemaVersion: 1
            profile: java21-junit
            limits:
              timeoutSec: 60
            suites:
              - id: basicos
                name: Basicos
                points: 100
                select:
                  classes:
                    - ej4.BasicTest
                scoring: proportional
            """;

    /** PUT payload matching SEED attributes except for the new image digest. */
    private static final String PUT_DIGEST_B_BODY = """
            {
              "display_name": "Java 21 + JUnit 5",
              "image": "%s",
              "desktop_toolchain_image": null,
              "cpus": 2.00,
              "pids": 512,
              "default_timeout_sec": 120,
              "default_memory_mb": 1024,
              "max_timeout_sec": 120,
              "max_memory_mb": 1024,
              "timeout_options_sec": [10, 20, 30, 60, 120],
              "memory_options_mb": [256, 512, 1024],
              "card_types": [
                {
                  "id": "methods",
                  "label": "Métodos específicos de una clase",
                  "selectors": [
                    {
                      "field": "classes",
                      "label": "Clase",
                      "format": "java-binary-name",
                      "min": 1,
                      "max": 1
                    },
                    {
                      "field": "methods",
                      "label": "Métodos",
                      "format": "java-identifier",
                      "min": 1,
                      "max": 100
                    }
                  ]
                },
                {
                  "id": "class",
                  "label": "Clase completa",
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
            """.formatted(DIGEST_B);

    /** PostgreSQL container for the integration test. */

    /** Web application context used to build MockMvc with Spring Security. */
    @Autowired
    private WebApplicationContext webApplicationContext;

    /** JDBC template for direct job insertion and cleanup. */
    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** Use case that builds the grading manifest of a stored job. */
    @Autowired
    private BuildGradingManifest buildGradingManifest;

    /** Use case that claims a dispatched job and serves its manifest. */
    @Autowired
    private ClaimGradingJob claimGradingJob;

    /** Parser and validator for grading.yml configurations. */
    @Autowired
    private GradingYamlParser gradingYamlParser;

    /** Accept path of a real execution: inserts the job and freezes the tool snapshot. */
    @Autowired
    private GradingJobRegistry jobRegistry;

    /** Read port for the grading profile catalog. */
    @Autowired
    private GradingProfileCatalog catalog;

    /** Writer port used to restore the canonical seed profile after each test. */
    @Autowired
    private GradingProfileWriter profileWriter;

    /** MockMvc client configured with the Spring Security filter chain. */
    private MockMvc mockMvc;

    /**
     * Registers dynamic PostgreSQL datasource and Hibernate properties.
     *
     * @param registry dynamic property registry
     */
    @DynamicPropertySource
    static void datasourceProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.defer-datasource-initialization", () -> "false");
    }

    /**
     * Runs Flyway migrations against the PostgreSQL container before tests.
     */

    /**
     * Initializes MockMvc with Spring Security before each test.
     */
    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    /**
     * Restores the java21-junit row to the canonical seed and deletes jobs.
     */
    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM execution_files");
        jdbcTemplate.update("DELETE FROM outbox_messages");
        jdbcTemplate.update("DELETE FROM grading_job");
        jdbcTemplate.update("DELETE FROM executions");
        profileWriter.save(GradingProfileTestFixtures.SEED);
    }

    /**
     * Case 1: an admin PUT changing only the image updates the manifest of the
     * next job in the same Spring context without restarting.
     *
     * @throws Exception if the MockMvc call fails
     */
    @Test
    void aNewDigestReachesTheManifestOfTheNextJob() throws Exception {
        final long jobA = acceptJob(CONFIG_WITHOUT_IMAGE);

        assertThat(buildGradingManifest.build(jobA).runner().image())
                .isEqualTo(GradingProfileTestFixtures.SEED.image());

        mockMvc.perform(put(PROFILE_ADMIN_PATH)
                        .header(HEADER_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HEADER_USER_ID, ADMIN_USER_ID)
                        .header(HEADER_ORGANIZATION_ID,
                                TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header(HEADER_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PUT_DIGEST_B_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.image").value(DIGEST_B));

        final long jobB = acceptJob(CONFIG_WITHOUT_IMAGE);

        assertThat(buildGradingManifest.build(jobB).runner().image())
                .isEqualTo(DIGEST_B);

        // Historical jobA retains its original runner image even after catalog digest changes
        assertThat(buildGradingManifest.build(jobA).runner().image())
                .isEqualTo(GradingProfileTestFixtures.SEED.image());

        final String imageJobA = jdbcTemplate.queryForObject(
                "SELECT runner_image FROM grading_job WHERE job_id = ?", String.class, jobA);
        assertThat(imageJobA).isEqualTo(GradingProfileTestFixtures.SEED.image());

        final String imageJobB = jdbcTemplate.queryForObject(
                "SELECT runner_image FROM grading_job WHERE job_id = ?", String.class, jobB);
        assertThat(imageJobB).isEqualTo(DIGEST_B);
    }

    /**
     * Case 2 (HU-12.3-T2, inverts the HU-8.2 rule): the manifest is built when claiming, but the image was
     * frozen when the job was accepted; a dispatched job not yet claimed keeps the original digest.
     *
     * @throws Exception if the MockMvc call fails
     */
    @Test
    void aDispatchedJobNotYetClaimedKeepsTheDigestFrozenAtAccept() throws Exception {
        final long jobId = acceptJob(CONFIG_WITHOUT_IMAGE);

        mockMvc.perform(put(PROFILE_ADMIN_PATH)
                        .header(HEADER_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HEADER_USER_ID, ADMIN_USER_ID)
                        .header(HEADER_ORGANIZATION_ID,
                                TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header(HEADER_USER_ROLES, ROLE_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PUT_DIGEST_B_BODY))
                .andExpect(status().isOk());

        final GradingManifest claimedManifest = claimGradingJob.claim(jobId, "run-1", 1);

        assertThat(claimedManifest.runner().image()).isEqualTo(GradingProfileTestFixtures.SEED.image());
        assertThat(buildGradingManifest.build(jobId).runner().image())
                .isEqualTo(GradingProfileTestFixtures.SEED.image());
    }

    /**
     * Case 3: after deactivating the profile, admission rejects new source
     * executions with 422 and GradingYamlParser rejects that profile.
     *
     * @throws Exception if a MockMvc call fails
     */
    @Test
    void deactivatedProfileIsRejectedByAdmissionAndByTheYmlValidator() throws Exception {
        mockMvc.perform(post(PROFILE_DEACTIVATE_PATH)
                        .header(HEADER_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HEADER_USER_ID, ADMIN_USER_ID)
                        .header(HEADER_ORGANIZATION_ID,
                                TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header(HEADER_USER_ROLES, ROLE_ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));

        final String studentId = "s-digest-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(post(EXECUTIONS_ENDPOINT))
                        .header("Idempotency-Key", "sub-digest:" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sourceBody(PROFILE_ID, studentId, "att-deactivated")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(JSON_CODE).value("SANDBOX_UNSUPPORTED_LANGUAGE"))
                .andExpect(jsonPath("$.params.profileId").value(PROFILE_ID));

        assertThatThrownBy(() -> gradingYamlParser.validateAndParse(VALID_YML))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .satisfies(ex -> assertThat(((InvalidGradingConfigurationException) ex).getField())
                        .isEqualTo("profile"))
                .hasMessageContaining(PROFILE_ID);
    }

    /**
     * Case 4: a PROFESSOR user receives 403 FORBIDDEN on PUT and the profile
     * image remains unchanged in the catalog.
     *
     * @throws Exception if the MockMvc call fails
     */
    @Test
    void aProfessorCannotChangeTheCatalog() throws Exception {
        mockMvc.perform(put(PROFILE_ADMIN_PATH)
                        .header(HEADER_PRINCIPAL_TYPE, PRINCIPAL_USER)
                        .header(HEADER_USER_ID, PROFESSOR_USER_ID)
                        .header(HEADER_ORGANIZATION_ID,
                                TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header(HEADER_USER_ROLES, ROLE_PROFESSOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PUT_DIGEST_B_BODY))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(JSON_CODE).value("FORBIDDEN"));

        assertThat(catalog.find(PROFILE_ID))
                .isPresent()
                .get()
                .extracting(GradingProfile::image)
                .isEqualTo(GradingProfileTestFixtures.SEED.image());

        final long jobId = insertJob(CONFIG_WITHOUT_IMAGE);
        assertThat(buildGradingManifest.build(jobId).runner().image())
                .isEqualTo(GradingProfileTestFixtures.SEED.image());
    }

    /**
     * Accepts a job through the real insert path (so it carries its tool snapshot) and moves it to
     * DISPATCHED on workflow run {@code run-1}, as the coordinator would.
     *
     * @param config stored grading_config JSON payload
     * @return generated job_id
     */
    private long acceptJob(final String config) {
        final UUID executionId = UUID.randomUUID();
        jobRegistry.insertPendingJob(executionId, UUID.randomUUID().toString(), PROFILE_ID,
                new GradingInputs(new RepoRef("owner/app", SHA), new RepoRef("owner/tests", SHA),
                        "template/tests/generated"), TestOrganizationIds.ORGANIZATION_ID);
        jdbcTemplate.update("UPDATE grading_job SET state = 'DISPATCHED', grading_config = CAST(? AS jsonb), "
                + "workflow_run_id = 'run-1', pipeline_target_id = 1 WHERE execution_id = ?::uuid",
                config, executionId);
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?::uuid", Long.class, executionId);
    }

    /**
     * Inserts a DISPATCHED grading_job row with the given JSON configuration,
     * dispatched to workflow run {@code run-1} (issue #567: a job without a
     * recorded run id is not claimable by a GitHub run).
     *
     * @param config stored grading_config JSON payload
     * @return generated job_id
     */
    private long insertJob(final String config) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, grading_config, "
                        + "workflow_run_id, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, ?, 'owner/app', ?, 'owner/tests', ?, 'template/tests/generated', "
                        + "'java21-junit', 'DISPATCHED', CAST(? AS jsonb), 'run-1', 1)",
                executionId, UUID.randomUUID().toString(), SHA, SHA, config);
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?::uuid", Long.class, executionId);
    }

    /**
     * Builds the source execution request body for admission tests.
     *
     * @param profileId language profile identifier
     * @param studentId student identifier
     * @param attemptId attempt identifier
     * @return JSON request body
     */
    private static String sourceBody(final String profileId,
                                     final String studentId,
                                     final String attemptId) {
        return "{"
                + "\"profile_id\":\"" + profileId + "\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"" + attemptId + "\","
                + "\"source\":{\"repo\":\"tpi-org/student-1\",\"sha\":\"" + SHA + "\"},"
                + "\"tests\":{\"repo\":\"tpi-org/private-tests\",\"sha\":\"" + SHA
                + "\",\"path\":\"challenges/ej1\"}"
                + "}";
    }
}
