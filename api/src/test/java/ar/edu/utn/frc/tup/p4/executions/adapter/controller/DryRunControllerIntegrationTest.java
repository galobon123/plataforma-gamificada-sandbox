package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end tests of {@code POST /executions/dry-run} (HU-9.2-T3) and of
 * {@code GET /executions/dry-run/{dryRunId}} (HU-9.2-T6) with PostgreSQL.
 * The GET tests accept a real dry-run and then move its row by JDBC, the
 * way the coordinator and the result acceptance would.
 */
@SpringBootTest
class DryRunControllerIntegrationTest extends AbstractPostgresTest {

    private static final String ENDPOINT = "/api/sandbox/executions/dry-run";

    private static final String SHA_40 = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    private static final String OTHER_SHA_40 = "0a1b2c3d4e5f60718293a4b5c6d7e8f901234567";

    /** A draft on a seeded profile (V21), without the optional image. */
    private static final String VALID_CONFIG = """
            schemaVersion: 1
            profile: java21-junit
            suites:
              - id: basicos
                name: "Casos basicos"
                points: 100
                select: { classes: ["ej4.BasicTest"] }
                scoring: proportional
            """;

    private static final String JSON_ERROR_CODE = "$.code";

    private static final String JSON_STATUS = "$.status";

    private static final String DRY_RUN_NOT_FOUND = "SANDBOX_DRY_RUN_NOT_FOUND";

    private static final String COMPLETED = "COMPLETED";

    private static final String COMPLETED_AT = "2026-10-16T14:04:02.987Z";

    /** The draft as the dispatch stores it in grading_config: 30, 40 and 30 points. */
    private static final String STORED_CONFIG = "{\"schemaVersion\":1,\"profile\":\"java21-junit\",\"suites\":["
            + storedSuite("base-tests", 30, "ar.edu.utn.dijkstra.BasicDijkstraTest") + ","
            + storedSuite("complex-graphs", 40, "ar.edu.utn.dijkstra.ComplexGraphTest") + ","
            + storedSuite("stress-suite", 30, "ar.edu.utn.dijkstra.StressPerformanceTest") + "]}";

    @DynamicPropertySource
    static void configureProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.flyway.user", postgres::getUsername);
        registry.add("spring.flyway.password", postgres::getPassword);
    }

    @BeforeAll
    static void runMigrations() {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .cleanDisabled(false)
                .load()
                .migrate();
    }

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM grading_job");
        this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM grading_job");
    }

    @Test
    void respondsAcceptedAndInsertsAPendingDryRunWithoutAnExecutionRow() throws Exception {
        final String teacher = newTeacher();
        final long executionsBefore = count("SELECT COUNT(*) FROM executions");
        final long outboxBefore = count("SELECT COUNT(*) FROM outbox_messages");

        final MvcResult result = mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40)))
                .andExpect(status().isAccepted())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.dry_run_id").isString())
                .andExpect(jsonPath("$.config_sha256").isString())
                .andReturn();

        final JsonNode response = objectMapper.readTree(result.getResponse().getContentAsString());
        final String dryRunId = response.get("dry_run_id").asText();
        final Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT * FROM grading_job WHERE requested_by = ?", teacher);
        assertThat(row.get("is_dry_run")).isEqualTo(true);
        assertThat(row.get("state")).isEqualTo("PENDING");
        assertThat(row.get("execution_id")).hasToString(dryRunId);
        assertThat(row.get("attempt_id")).isEqualTo(dryRunId);
        assertThat(row.get("profile_id")).isEqualTo("java21-junit");
        assertThat(row.get("draft_config")).isEqualTo(VALID_CONFIG);
        assertThat(row.get("config_sha256")).isEqualTo(response.get("config_sha256").asText());
        assertThat(row.get("source_repo")).isEqualTo("docente/solucion");
        assertThat(row.get("tests_path")).isEqualTo("challenges/ej1");
        assertThat(count("SELECT COUNT(*) FROM executions")).isEqualTo(executionsBefore);
        assertThat(count("SELECT COUNT(*) FROM outbox_messages")).isEqualTo(outboxBefore);
    }

    @Test
    void twoDryRunsWithTheSameSourceShaCreateTwoJobs() throws Exception {
        final String teacher = newTeacher();

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40)))
                .andExpect(status().isAccepted());
        jdbcTemplate.update("UPDATE grading_job SET state = 'COMPLETED' WHERE requested_by = ?", teacher);
        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40)))
                .andExpect(status().isAccepted());

        assertThat(countJobs(teacher)).isEqualTo(2);
    }

    @Test
    void respondsBadRequestWhenTheBodyCarriesStudentId() throws Exception {
        assertExtraKeyIsRejected("student_id", "s-1");
    }

    @Test
    void respondsBadRequestWhenTheBodyCarriesCourseId() throws Exception {
        assertExtraKeyIsRejected("course_id", "c-1");
    }

    @Test
    void respondsBadRequestWhenTheBodyCarriesAttemptId() throws Exception {
        assertExtraKeyIsRejected("attempt_id", "a-1");
    }

    @Test
    void respondsBadRequestWhenTheBodyCarriesProfileId() throws Exception {
        assertExtraKeyIsRejected("profile_id", "java21-junit");
    }

    @Test
    void respondsBadRequestWhenTheBodyUsesCamelCaseKeys() throws Exception {
        final String teacher = newTeacher();
        final String camel = body(VALID_CONFIG, SHA_40).replace("grading_config", "gradingConfig");

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(camel))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(JSON_ERROR_CODE).value("BAD_REQUEST"));

        assertThat(countJobs(teacher)).isZero();
    }

    @Test
    void respondsBadRequestWhenTheConfigExceedsTheByteCap() throws Exception {
        final String teacher = newTeacher();
        // 3-byte characters: under 262144 characters, over 262144 bytes.
        final String oversized = "#" + "€".repeat(100_000);

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(oversized, SHA_40)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(JSON_ERROR_CODE).value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.params.field").value("grading_config"))
                .andExpect(jsonPath("$.params.max_bytes").value(262144))
                .andExpect(jsonPath("$.errors[0].field").value("grading_config"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_TOO_LONG"))
                .andExpect(jsonPath("$.errors[0].params.max").value(262144));

        assertThat(countJobs(teacher)).isZero();
    }

    @Test
    void acceptsAConfigOfExactly256KiB() throws Exception {
        final String teacher = newTeacher();
        final byte[] validBytes = VALID_CONFIG.getBytes(StandardCharsets.UTF_8);
        final int paddingNeeded = 262_144 - validBytes.length;
        final String exactSize = VALID_CONFIG + "#" + "a".repeat(paddingNeeded - 1);

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(exactSize, SHA_40)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"));

        assertThat(countJobs(teacher)).isEqualTo(1);
    }

    @Test
    void respondsBadRequestWhenTheConfigIsOneByteOver256KiB() throws Exception {
        final String teacher = newTeacher();
        final byte[] validBytes = VALID_CONFIG.getBytes(StandardCharsets.UTF_8);
        final int paddingNeeded = 262_145 - validBytes.length;
        final String oversized = VALID_CONFIG + "#" + "a".repeat(paddingNeeded - 3) + "ñ";

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(oversized, SHA_40)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(JSON_ERROR_CODE).value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.params.field").value("grading_config"))
                .andExpect(jsonPath("$.params.max_bytes").value(262144))
                .andExpect(jsonPath("$.errors[0].field").value("grading_config"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_TOO_LONG"))
                .andExpect(jsonPath("$.errors[0].params.max").value(262144));

        assertThat(countJobs(teacher)).isZero();
    }

    @Test
    void respondsUnprocessableWhenTheConfigIsInvalid() throws Exception {
        final String teacher = newTeacher();

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("schemaVersion: 1\nprofile: java21-junit\n", SHA_40)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath(JSON_ERROR_CODE).value("SANDBOX_INVALID_GRADING_CONFIG"))
                .andExpect(jsonPath("$.params.field").value("suites"));

        assertThat(countJobs(teacher)).isZero();
    }

    @Test
    void respondsUnprocessableInvalidConfigWhenTheProfileKeyIsMissing() throws Exception {
        final String teacher = newTeacher();

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG.replace("profile: java21-junit\n", ""), SHA_40)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath(JSON_ERROR_CODE).value("SANDBOX_INVALID_GRADING_CONFIG"))
                .andExpect(jsonPath("$.params.field").value("profile"));

        assertThat(countJobs(teacher)).isZero();
    }

    @Test
    void respondsUnprocessableWhenTheProfileIsUnknown() throws Exception {
        final String teacher = newTeacher();

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG.replace("java21-junit", "cobol-85"), SHA_40)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath(JSON_ERROR_CODE).value("SANDBOX_UNSUPPORTED_LANGUAGE"));

        assertThat(countJobs(teacher)).isZero();
    }

    @Test
    void respondsBadRequestWhenTheUserIdExceedsTheColumn() throws Exception {
        final String teacher = "p".repeat(101);

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(JSON_ERROR_CODE).value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.params.field").value("requested_by"));

        assertThat(countJobs(teacher)).isZero();
    }

    @Test
    void respondsForbiddenForAStudent() throws Exception {
        mockMvc.perform(post(ENDPOINT)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "11111111-1111-4111-8111-111111111116")
                        .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(JSON_ERROR_CODE).value("FORBIDDEN"));
    }

    @Test
    void respondsForbiddenForAServicePrincipal() throws Exception {
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(post(ENDPOINT))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(JSON_ERROR_CODE).value("FORBIDDEN"));
    }

    @Test
    void respondsUnauthorizedWithoutIdentity() throws Exception {
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath(JSON_ERROR_CODE).value("UNAUTHENTICATED"));
    }

    @Test
    void theDryRunIdIsNotReadableThroughGetExecutions() throws Exception {
        final String dryRunId = acceptADryRun(newTeacher());

        mockMvc.perform(TestServiceIdentity.withServiceIdentity(get("/api/sandbox/executions/{id}", dryRunId)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath(JSON_ERROR_CODE).value("SANDBOX_EXECUTION_NOT_FOUND"));
    }

    @Test
    void aRealSubmissionWhoseAttemptIdEqualsADryRunIdIsAcceptedAsNew() throws Exception {
        final String dryRunId = acceptADryRun(newTeacher());
        final String studentId = "s-dry-" + UUID.randomUUID().toString().substring(0, 8);
        final String submission = "{"
                + "\"profile_id\":\"java21-junit\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"" + dryRunId + "\","
                + "\"source\":{\"repo\":\"docente/solucion\",\"sha\":\"" + SHA_40 + "\"},"
                + "\"tests\":{\"repo\":\"docente/tests\",\"sha\":\"" + OTHER_SHA_40
                + "\",\"path\":\"challenges/ej1\"}}";

        mockMvc.perform(TestServiceIdentity.withServiceIdentity(post("/api/sandbox/executions"))
                        .header("Idempotency-Key", "dry-collision:" + studentId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submission))
                .andExpect(status().isAccepted());

        assertThat(count("SELECT COUNT(*) FROM executions WHERE student_id = '" + studentId + "'")).isEqualTo(1);
    }

    @Test
    void reportsQueuedForPendingAndDispatched() throws Exception {
        // Both stay in flight: HU-9.4-T1 allows one per challenge, so they need two challenges.
        final String pending = acceptADryRun(newTeacher(), "challenges/ej1");
        final String dispatched = acceptADryRun(newTeacher(), "challenges/ej2");
        moveTo(dispatched, "DISPATCHED", null, null, null, null);

        for (final String dryRunId : new String[] {pending, dispatched}) {
            getDryRun(dryRunId)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath(JSON_STATUS).value("QUEUED"))
                    .andExpect(jsonPath("$.created_at").isString())
                    .andExpect(jsonPath("$.completed_at").doesNotExist())
                    .andExpect(jsonPath("$.score").doesNotExist());
        }
    }

    @Test
    void reportsRunning() throws Exception {
        final String dryRunId = acceptADryRun(newTeacher());
        moveTo(dryRunId, "RUNNING", null, null, null, null);

        getDryRun(dryRunId)
                .andExpect(status().isOk())
                .andExpect(jsonPath(JSON_STATUS).value("RUNNING"))
                .andExpect(jsonPath("$.completed_at").doesNotExist());
    }

    @Test
    void reportsInternalErrorForInfraFailedAndTimedOut() throws Exception {
        for (final String state : new String[] {"INFRA_FAILED", "TIMED_OUT"}) {
            final String dryRunId = acceptADryRun(newTeacher());
            moveTo(dryRunId, state, null, null, null, COMPLETED_AT);

            getDryRun(dryRunId)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath(JSON_STATUS).value("INTERNAL_ERROR"))
                    .andExpect(jsonPath("$.completed_at").value("2026-10-16T14:04:02Z"))
                    .andExpect(jsonPath("$.score").doesNotExist());
        }
    }

    @Test
    void reportsCompletedWithScoreSuitesAndTests() throws Exception {
        final String dryRunId = completedDryRun(COMPLETED, STORED_CONFIG);

        getDryRun(dryRunId)
                .andExpect(status().isOk())
                .andExpect(jsonPath(JSON_STATUS).value(COMPLETED))
                .andExpect(jsonPath("$.completed_at").value("2026-10-16T14:04:02Z"))
                .andExpect(jsonPath("$.score.earned").value(70.0))
                .andExpect(jsonPath("$.score.max").value(100.0))
                .andExpect(jsonPath("$.compilation.status").value("OK"))
                .andExpect(jsonPath("$.suites.length()").value(3))
                .andExpect(jsonPath("$.suites[0].id").value("base-tests"))
                .andExpect(jsonPath("$.suites[0].status").value(COMPLETED))
                .andExpect(jsonPath("$.suites[0].score.earned").value(30.0))
                .andExpect(jsonPath("$.suites[0].score.max").value(30.0))
                .andExpect(jsonPath("$.suites[0].passed_tests").value(2))
                .andExpect(jsonPath("$.suites[0].total_tests").value(2))
                .andExpect(jsonPath("$.suites[1].score.earned").value(40.0))
                .andExpect(jsonPath("$.suites[1].score.max").value(40.0))
                .andExpect(jsonPath("$.suites[2].id").value("stress-suite"))
                .andExpect(jsonPath("$.suites[2].score.earned").value(0.0))
                .andExpect(jsonPath("$.suites[2].score.max").value(30.0))
                .andExpect(jsonPath("$.suites[2].passed_tests").value(0))
                .andExpect(jsonPath("$.suites[2].total_tests").value(3))
                .andExpect(jsonPath("$.tests.length()").value(7))
                .andExpect(jsonPath("$.tests[4].suite").value("stress-suite"))
                .andExpect(jsonPath("$.tests[4].class_name").value("ar.edu.utn.dijkstra.StressPerformanceTest"))
                .andExpect(jsonPath("$.tests[4].status").value("FAILED"));
    }

    @Test
    void reportsTimeoutAndMemoryLimitWithScoreButWithoutSuites() throws Exception {
        final Map<String, String> expected = Map.of("TIMEOUT", "TIMEOUT", "OOM", "MEMORY_LIMIT");
        for (final Map.Entry<String, String> agent : expected.entrySet()) {
            final String dryRunId = completedDryRun(agent.getKey(), STORED_CONFIG);

            getDryRun(dryRunId)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath(JSON_STATUS).value(agent.getValue()))
                    .andExpect(jsonPath("$.score.earned").value(70.0))
                    .andExpect(jsonPath("$.suites").doesNotExist())
                    .andExpect(jsonPath("$.tests").doesNotExist())
                    .andExpect(jsonPath("$.compilation").doesNotExist());
        }
    }

    @Test
    void reportsInternalErrorForACompletedJobWithInfraError() throws Exception {
        final String dryRunId = acceptADryRun(newTeacher());
        moveTo(dryRunId, COMPLETED, agentResult("INFRA_ERROR"), null, STORED_CONFIG, COMPLETED_AT);

        getDryRun(dryRunId)
                .andExpect(status().isOk())
                .andExpect(jsonPath(JSON_STATUS).value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.completed_at").value("2026-10-16T14:04:02Z"))
                .andExpect(jsonPath("$.score").doesNotExist())
                .andExpect(jsonPath("$.suites").doesNotExist());
    }

    @Test
    void omitsPerSuiteScoresWhenTheStoredConfigIsNoLongerValid() throws Exception {
        final String dryRunId = completedDryRun(COMPLETED, "{\"schemaVersion\":1,\"profile\":\"java21-junit\"}");

        getDryRun(dryRunId)
                .andExpect(status().isOk())
                .andExpect(jsonPath(JSON_STATUS).value(COMPLETED))
                .andExpect(jsonPath("$.score.earned").value(70.0))
                .andExpect(jsonPath("$.suites.length()").value(3))
                .andExpect(jsonPath("$.suites[0].status").value(COMPLETED))
                .andExpect(jsonPath("$.suites[0].score").doesNotExist())
                .andExpect(jsonPath("$.suites[0].passed_tests").doesNotExist());
    }

    @Test
    void echoesTheConfigSha256() throws Exception {
        final String teacher = newTeacher();
        final String dryRunId = acceptADryRun(teacher);
        final String stored = jdbcTemplate.queryForObject(
                "SELECT config_sha256 FROM grading_job WHERE requested_by = ?", String.class, teacher);

        getDryRun(dryRunId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dry_run_id").value(dryRunId))
                .andExpect(jsonPath("$.config_sha256").value(stored));
    }

    @Test
    void respondsNotFoundForAnUnknownId() throws Exception {
        final String unknown = UUID.randomUUID().toString();

        getDryRun(unknown)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath(JSON_ERROR_CODE).value(DRY_RUN_NOT_FOUND))
                .andExpect(jsonPath("$.params.dryRunId").value(unknown));
    }

    @Test
    void respondsNotFoundForAMalformedId() throws Exception {
        getDryRun("not-a-uuid")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath(JSON_ERROR_CODE).value(DRY_RUN_NOT_FOUND))
                .andExpect(jsonPath("$.params.dryRunId").value("not-a-uuid"));
    }

    @Test
    void respondsNotFoundForARealExecutionId() throws Exception {
        final String studentId = "s-get-" + UUID.randomUUID().toString().substring(0, 8);
        final MvcResult accepted = mockMvc.perform(
                        TestServiceIdentity.withServiceIdentity(post("/api/sandbox/executions"))
                                .header("Idempotency-Key", "dry-get:" + studentId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(realSubmission(studentId)))
                .andExpect(status().isAccepted())
                .andReturn();
        final String executionId = objectMapper.readTree(accepted.getResponse().getContentAsString())
                .get("execution_id").asText();

        getDryRun(executionId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath(JSON_ERROR_CODE).value(DRY_RUN_NOT_FOUND));
    }

    @Test
    void getRespondsForbiddenForAStudent() throws Exception {
        final String dryRunId = acceptADryRun(newTeacher());

        mockMvc.perform(get(ENDPOINT + "/{id}", dryRunId)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "11111111-1111-4111-8111-111111111116")
                        .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(JSON_ERROR_CODE).value("FORBIDDEN"));
    }

    @Test
    void getRespondsForbiddenForAServicePrincipal() throws Exception {
        final String dryRunId = acceptADryRun(newTeacher());

        mockMvc.perform(TestServiceIdentity.withServiceIdentity(get(ENDPOINT + "/{id}", dryRunId)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(JSON_ERROR_CODE).value("FORBIDDEN"));
    }

    @Test
    void getRespondsUnauthorizedWithoutIdentity() throws Exception {
        mockMvc.perform(get(ENDPOINT + "/{id}", UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath(JSON_ERROR_CODE).value("UNAUTHENTICATED"));
    }

    @Test
    void neverExposesStdoutStderrEvidenceOrJobId() throws Exception {
        final String dryRunId = completedDryRun(COMPLETED, STORED_CONFIG);

        final String body = getDryRun(dryRunId)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("stdout", "stderr", "evidence", "job_id", "jobId", "message",
                "assertion-secret");
    }

    @Test
    void respondsNotFoundWhenQueriedByAnotherTeacher() throws Exception {
        final String author = newTeacher();
        final String otherTeacher = newTeacher();
        final String dryRunId = acceptADryRun(author);

        getDryRunAsTeacher(dryRunId, otherTeacher)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath(JSON_ERROR_CODE).value(DRY_RUN_NOT_FOUND))
                .andExpect(jsonPath("$.params.dryRunId").value(dryRunId));
    }

    @Test
    void allowsAuthorToQueryTheirOwnDryRun() throws Exception {
        final String author = newTeacher();
        final String dryRunId = acceptADryRun(author);

        getDryRunAsTeacher(dryRunId, author)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dry_run_id").value(dryRunId));
    }

    @Test
    void allowsAdminToQueryAnyDryRun() throws Exception {
        final String author = newTeacher();
        final String dryRunId = acceptADryRun(author);

        getDryRunAsAdmin(dryRunId, "11111111-1111-4111-8111-111111111117")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dry_run_id").value(dryRunId));
    }

    private ResultActions getDryRun(final String dryRunId) throws Exception {
        String requester = newTeacher();
        try {
            final UUID parsed = UUID.fromString(dryRunId);
            final java.util.List<String> requesters = jdbcTemplate.query(
                    "SELECT requested_by FROM grading_job WHERE execution_id = ?",
                    (rs, rowNum) -> rs.getString("requested_by"),
                    parsed);
            if (!requesters.isEmpty() && requesters.get(0) != null) {
                requester = requesters.get(0);
            }
        } catch (IllegalArgumentException ignored) {
            // A malformed id keeps a newly generated teacher principal.
        }
        return mockMvc.perform(asTeacher(get(ENDPOINT + "/{id}", dryRunId), requester));
    }

    private ResultActions getDryRunAsTeacher(final String dryRunId, final String teacherId) throws Exception {
        return mockMvc.perform(asTeacher(get(ENDPOINT + "/{id}", dryRunId), teacherId));
    }

    private ResultActions getDryRunAsAdmin(final String dryRunId, final String adminId) throws Exception {
        return mockMvc.perform(asAdmin(get(ENDPOINT + "/{id}", dryRunId), adminId));
    }

    private static MockHttpServletRequestBuilder asAdmin(final MockHttpServletRequestBuilder builder,
                                                         final String adminId) {
        return builder
                .header("X-Principal-Type", "user")
                .header("X-User-Id", adminId)
                .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString())
                .header("X-User-Roles", "ADMIN");
    }

    /** A dry-run whose result was accepted with 70/100, as ReceiveGradingResult leaves it. */
    private String completedDryRun(final String agentStatus, final String storedConfig) throws Exception {
        final String dryRunId = acceptADryRun(newTeacher());
        moveTo(dryRunId, COMPLETED, agentResult(agentStatus), "70.00", storedConfig, COMPLETED_AT);
        return dryRunId;
    }

    private void moveTo(final String dryRunId, final String state, final String result, final String earned,
                        final String storedConfig, final String completedAt) {
        jdbcTemplate.update("UPDATE grading_job SET state = ?, result = ?::jsonb, "
                        + "score_earned = ?::numeric, score_max = ?::numeric, grading_config = ?::jsonb, "
                        + "completed_at = ?::timestamptz WHERE execution_id = ?::uuid",
                state, result, earned, earned == null ? null : "100.00", storedConfig, completedAt, dryRunId);
    }

    private static String storedSuite(final String id, final int points, final String testClass) {
        return "{\"id\":\"" + id + "\",\"name\":\"" + id + "\",\"points\":" + points
                + ",\"select\":{\"classes\":[\"" + testClass + "\"]},\"scoring\":\"proportional\"}";
    }

    /** base-tests 2/2, complex-graphs 2/2, stress-suite 0/3, with fields the GET must drop. */
    private static String agentResult(final String status) {
        return "{\"status\":\"" + status + "\",\"compilation\":{\"status\":\"OK\"},\"suites\":["
                + reportedSuite("base-tests", "ar.edu.utn.dijkstra.BasicDijkstraTest", "a", "b") + ","
                + reportedSuite("complex-graphs", "ar.edu.utn.dijkstra.ComplexGraphTest", "a", "b") + ","
                + reportedSuite("stress-suite", "ar.edu.utn.dijkstra.StressPerformanceTest", "a", "b", "c")
                + "],\"tests\":["
                + reportedTest("base-tests", "ar.edu.utn.dijkstra.BasicDijkstraTest", "a", "PASSED") + ","
                + reportedTest("base-tests", "ar.edu.utn.dijkstra.BasicDijkstraTest", "b", "PASSED") + ","
                + reportedTest("complex-graphs", "ar.edu.utn.dijkstra.ComplexGraphTest", "a", "PASSED") + ","
                + reportedTest("complex-graphs", "ar.edu.utn.dijkstra.ComplexGraphTest", "b", "PASSED") + ","
                + reportedTest("stress-suite", "ar.edu.utn.dijkstra.StressPerformanceTest", "a", "FAILED") + ","
                + reportedTest("stress-suite", "ar.edu.utn.dijkstra.StressPerformanceTest", "b", "FAILED") + ","
                + reportedTest("stress-suite", "ar.edu.utn.dijkstra.StressPerformanceTest", "c", "FAILED")
                + "],\"stdout\":\"out\",\"stderr\":\"err\",\"evidence\":{\"job_id\":42}}";
    }

    private static String reportedSuite(final String id, final String testClass, final String... methods) {
        final StringBuilder discovered = new StringBuilder();
        for (final String method : methods) {
            if (!discovered.isEmpty()) {
                discovered.append(',');
            }
            discovered.append("{\"class_name\":\"").append(testClass)
                    .append("\",\"method_name\":\"").append(method).append("\"}");
        }
        return "{\"id\":\"" + id + "\",\"status\":\"COMPLETED\",\"discovered\":[" + discovered + "]}";
    }

    private static String reportedTest(final String suite, final String testClass, final String method,
                                       final String status) {
        return "{\"suite\":\"" + suite + "\",\"class_name\":\"" + testClass + "\",\"method_name\":\""
                + method + "\",\"tags\":[],\"status\":\"" + status + "\",\"message\":\"assertion-secret\"}";
    }

    private static String realSubmission(final String studentId) {
        return "{"
                + "\"profile_id\":\"java21-junit\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"attempt-" + studentId + "\","
                + "\"source\":{\"repo\":\"docente/solucion\",\"sha\":\"" + SHA_40 + "\"},"
                + "\"tests\":{\"repo\":\"docente/tests\",\"sha\":\"" + OTHER_SHA_40
                + "\",\"path\":\"challenges/ej1\"}}";
    }

    private String acceptADryRun(final String teacher) throws Exception {
        return acceptADryRun(teacher, "challenges/ej1");
    }

    private String acceptADryRun(final String teacher, final String testsPath) throws Exception {
        final MvcResult accepted = mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40, testsPath)))
                .andExpect(status().isAccepted())
                .andReturn();
        return objectMapper.readTree(accepted.getResponse().getContentAsString()).get("dry_run_id").asText();
    }

    private void assertExtraKeyIsRejected(final String key, final String value) throws Exception {
        final String teacher = newTeacher();
        final String withExtra = body(VALID_CONFIG, SHA_40)
                .replaceFirst("^\\{", "{\"" + key + "\":\"" + value + "\",");

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(withExtra))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(JSON_ERROR_CODE).value("BAD_REQUEST"));

        assertThat(countJobs(teacher)).isZero();
    }

    @Test
    void respondsTooManyRequestsWhenChallengeExceedsHourlyLimit() throws Exception {
        final String teacher = newTeacher();
        final Instant now = Instant.now();
        for (int i = 0; i < 10; i++) {
            insertJob(UUID.randomUUID(), "docente/tests", "challenges/ej1",
                    "COMPLETED", true, now.minusSeconds(600 - i * 10));
        }

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40)))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, matchesPattern("^[1-9][0-9]*$")))
                .andExpect(jsonPath(JSON_ERROR_CODE).value("SANDBOX_DRY_RUN_RATE_LIMITED"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.params.retryAfterSeconds").isNumber());

        assertThat(countJobs(teacher)).isZero();
        assertThat(count("SELECT COUNT(*) FROM grading_job WHERE is_dry_run = true")).isEqualTo(10);
    }

    @Test
    void respondsTooManyRequestsWhenChallengeHasDryRunInProgress() throws Exception {
        final String teacher = newTeacher();
        insertJob(UUID.randomUUID(), "docente/tests", "challenges/ej1",
                "RUNNING", true, Instant.now());

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40)))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, matchesPattern("^[1-9][0-9]*$")))
                .andExpect(jsonPath(JSON_ERROR_CODE).value("SANDBOX_DRY_RUN_IN_PROGRESS"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.params.retryAfterSeconds").isNumber());

        assertThat(countJobs(teacher)).isZero();
        assertThat(count("SELECT COUNT(*) FROM grading_job WHERE is_dry_run = true")).isEqualTo(1);
    }

    @Test
    void doesNotBlockDifferentChallengeWhenOneIsRateLimited() throws Exception {
        final String teacher = newTeacher();
        final Instant now = Instant.now();
        for (int i = 0; i < 10; i++) {
            insertJob(UUID.randomUUID(), "docente/tests", "challenges/ej1",
                    "COMPLETED", true, now.minusSeconds(600 - i * 10));
        }

        final String otherChallengeBody = body(VALID_CONFIG, SHA_40, "docente/tests-other", "challenges/ej2");
        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(otherChallengeBody))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"));

        assertThat(countJobs(teacher)).isEqualTo(1);
    }

    private void insertJob(final UUID executionId, final String repo, final String path,
                           final String state, final boolean dryRun, final Instant createdAt) {
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, is_dry_run, "
                        + "draft_config, config_sha256, created_at, updated_at, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'docente/solucion', ?, ?, ?, ?, 'java21-junit', ?, ?, ?, ?, ?, ?, 1)",
                executionId, executionId.toString(), SHA_40, repo, SHA_40, path, state, dryRun,
                dryRun ? "{}" : null, dryRun ? "b".repeat(64) : null,
                Timestamp.from(createdAt), Timestamp.from(createdAt));
    }

    private String body(final String gradingConfig, final String sourceSha,
                        final String testsRepo, final String testsPath) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "grading_config", gradingConfig,
                "source", Map.of("repo", "docente/solucion", "sha", sourceSha),
                "tests", Map.of("repo", testsRepo, "sha", SHA_40, "path", testsPath)));
    }

    private static String newTeacher() {
        return UUID.randomUUID().toString();
    }

    private static MockHttpServletRequestBuilder asTeacher(final MockHttpServletRequestBuilder builder,
                                                           final String teacherId) {
        return builder
                .header("X-Principal-Type", "user")
                .header("X-User-Id", teacherId)
                .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString())
                .header("X-User-Roles", "PROFESSOR");
    }

    private String body(final String gradingConfig, final String sourceSha) throws Exception {
        return body(gradingConfig, sourceSha, "challenges/ej1");
    }

    private String body(final String gradingConfig, final String sourceSha, final String testsPath)
            throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "grading_config", gradingConfig,
                "source", Map.of("repo", "docente/solucion", "sha", sourceSha),
                "tests", Map.of("repo", "docente/tests", "sha", SHA_40, "path", testsPath)));
    }

    private long countJobs(final String teacherId) {
        return count("SELECT COUNT(*) FROM grading_job WHERE requested_by = '" + teacherId + "'");
    }

    private long count(final String sql) {
        final Long total = jdbcTemplate.queryForObject(sql, Long.class);
        return total == null ? 0 : total;
    }
}
