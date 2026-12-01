package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HU-12.2-T2: {@code evaluation_ref} on {@code POST /executions}. Requests without the
 * field are covered by {@link CreateExecutionIntegrationTest} and must not change.
 */
@SpringBootTest
class CreateExecutionEvaluationRefIntegrationTest extends AbstractPostgresTest {

    private static final String ENDPOINT = "/api/sandbox/executions";

    private static final int CONCURRENCY_ROUNDS = 8;

    private static final String SHA_40 = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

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
        this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .defaultRequest(TestServiceIdentity.withServiceIdentity(post("/")))
                .build();
    }

    @Test
    void respondsBadRequestWhenEvaluationRefHasAForbiddenCharacter() throws Exception {
        final String studentId = uniqueId("s-refchar-");

        mockMvc.perform(request(body(studentId, "att-1", "pmd 1")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("evaluation_ref"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_INVALID_FORMAT"));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    @Test
    void respondsBadRequestWhenEvaluationRefExceedsTheStoredLimit() throws Exception {
        final String studentId = uniqueId("s-reflen-");

        mockMvc.perform(request(body(studentId, "att-1", "r".repeat(101))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("evaluation_ref"))
                .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_TOO_LONG"))
                .andExpect(jsonPath("$.errors[0].params.max").value(100));

        assertEquals(0, ExecutionCounts.countExecutionsForStudent(jdbcTemplate, studentId));
    }

    @Test
    void derivesTheIdempotencyKeyFromTheSubmissionAndTheRefWhenTheHeaderIsAbsent() throws Exception {
        final String ref = uniqueId("ref:pmd.") + "_v-1";

        final String executionId = acceptedExecutionId(request(body(uniqueId("s-refkey-"), uniqueId("att-"), ref)));

        final String key = storedIdempotencyKey(executionId);
        assertTrue(key.startsWith("eval:") && key.length() <= 100 && !key.contains(ref), key);
    }

    @Test
    void derivesTheIdempotencyKeyWhenTheHeaderIsBlank() throws Exception {
        final String ref = uniqueId("ref-blank-");

        final String executionId = acceptedExecutionId(
                request(body(uniqueId("s-refblank-"), uniqueId("att-"), ref)).header("Idempotency-Key", "  "));

        assertTrue(storedIdempotencyKey(executionId).startsWith("eval:"));
    }

    @Test
    void theSameRefOnTwoDifferentSubmissionsDoesNotCollideWithoutHeader() throws Exception {
        final String ref = uniqueId("ref-shared-");

        final String first = acceptedExecutionId(request(body(uniqueId("s-a-"), uniqueId("att-a-"), ref)));
        final String second = acceptedExecutionId(request(body(uniqueId("s-b-"), uniqueId("att-b-"), ref)));

        assertNotEquals(first, second);
    }

    @Test
    void repeatingTheRefWithoutHeaderReturnsTheSameExecution() throws Exception {
        final String attemptId = uniqueId("att-");
        final String studentId = uniqueId("s-rep-");
        final String ref = uniqueId("ref-rep-");

        final String first = acceptedExecutionId(request(body(studentId, attemptId, ref)));
        final String second = acceptedExecutionId(request(body(studentId, attemptId, ref)));

        assertEquals(first, second);
    }

    @Test
    void keepsTheExplicitIdempotencyKeyWhenBothAreSent() throws Exception {
        final String key = uniqueId("key-both-");

        mockMvc.perform(request(body(uniqueId("s-refboth-"), uniqueId("att-"), uniqueId("ref-both-")))
                        .header("Idempotency-Key", key))
                .andExpect(status().isAccepted());

        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM executions WHERE idempotency_key = ?", Integer.class, key));
    }

    @Test
    void stillRespondsUnprocessableWithoutHeaderNorEvaluationRef() throws Exception {
        mockMvc.perform(request(body(uniqueId("s-nokey-"), "att-1", null)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SANDBOX_MISSING_IDEMPOTENCY_KEY"));
    }

    @Test
    void twoEvaluationRefsOnTheSameSubmissionCreateTwoExecutions() throws Exception {
        final String studentId = uniqueId("s-tworefs-");
        final String attemptId = uniqueId("att-");
        final String grade = uniqueId("grade-");
        final String pmd = uniqueId("pmd-");

        final String first = acceptedExecutionId(request(body(studentId, attemptId, grade)));
        final String second = acceptedExecutionId(request(body(studentId, attemptId, pmd)));

        assertNotEquals(first, second);
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_job WHERE attempt_id = ? AND evaluation_ref IN (?, ?)",
                Integer.class, attemptId, grade, pmd));
    }

    // HU-12.3-T3: tests and analysis are two evaluations of the same submission, each with its own
    // profile and its own tests path (one grading.yml per evaluation), never one mixed grading.yml.
    @Test
    void testsAndAnalysisOnTheSameSubmissionAreTwoEvaluationsWithTheirOwnProfile() throws Exception {
        final String analysisProfile = "java21-analysis-t3";
        copyTheJunitProfileAs(analysisProfile);
        try {
            final String studentId = uniqueId("s-split-");
            final String attemptId = uniqueId("att-");

            final String tests = acceptedExecutionId(request(
                    body(studentId, attemptId, "tests", "challenges/ej1")));
            final String analysis = acceptedExecutionId(request(
                    body(studentId, attemptId, "analysis:pmd", "challenges/ej1-pmd", analysisProfile)));

            assertNotEquals(tests, analysis);
            assertEquals(List.of(
                    Map.of("evaluation_ref", "analysis:pmd", "profile_id", analysisProfile,
                            "tests_path", "challenges/ej1-pmd"),
                    Map.of("evaluation_ref", "tests", "profile_id", "java21-junit",
                            "tests_path", "challenges/ej1")),
                    jdbcTemplate.queryForList("SELECT evaluation_ref, profile_id, tests_path FROM grading_job "
                            + "WHERE attempt_id = ? ORDER BY evaluation_ref", attemptId));
        } finally {
            jdbcTemplate.update("DELETE FROM grading_profile WHERE id = ?", analysisProfile);
        }
    }

    @Test
    void repeatingAnEvaluationRefReturnsTheSameExecutionEvenWithANewIdempotencyKey() throws Exception {
        final String studentId = uniqueId("s-refreplay-");
        final String attemptId = uniqueId("att-");
        final String grade = uniqueId("grade-");
        final String pmd = uniqueId("pmd-");
        final String body = body(studentId, attemptId, grade);

        final String first = acceptedExecutionId(request(body).header("Idempotency-Key", uniqueId("k1-")));
        final String second = acceptedExecutionId(request(body).header("Idempotency-Key", uniqueId("k2-")));
        final String third = acceptedExecutionId(request(body));

        assertEquals(first, second);
        assertEquals(first, third);
        assertEquals(1, countJobs(attemptId));
    }

    @Test
    void repeatingAnEvaluationRefWithDifferentContentRespondsConflict() throws Exception {
        final String studentId = uniqueId("s-refconf-");
        final String attemptId = uniqueId("att-");
        final String grade = uniqueId("grade-");
        final String pmd = uniqueId("pmd-");
        acceptedExecutionId(request(body(studentId, attemptId, grade)).header("Idempotency-Key", uniqueId("k1-")));

        mockMvc.perform(request(body(studentId, attemptId, grade, "challenges/ej2"))
                        .header("Idempotency-Key", uniqueId("k2-")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SANDBOX_IDEMPOTENCY_CONFLICT"));

        assertEquals(1, countJobs(attemptId));
    }

    @Test
    void aRequestWithoutEvaluationRefDoesNotReplayAJobOfAnEvaluationRef() throws Exception {
        final String studentId = uniqueId("s-legacy-");
        final String attemptId = uniqueId("att-");
        final String grade = uniqueId("grade-");
        final String pmd = uniqueId("pmd-");

        final String withRef = acceptedExecutionId(request(body(studentId, attemptId, pmd)));
        final String legacy = acceptedExecutionId(
                request(body(studentId, attemptId, null)).header("Idempotency-Key", uniqueId("k-")));
        final String legacyReplay = acceptedExecutionId(
                request(body(studentId, attemptId, null)).header("Idempotency-Key", uniqueId("k-")));

        assertNotEquals(withRef, legacy);
        assertEquals(legacy, legacyReplay);
        assertEquals(2, countJobs(attemptId));
    }

    @Test
    void concurrentRequestsWithTheSameEvaluationRefCreateOneJob() throws Exception {
        final ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < CONCURRENCY_ROUNDS; round++) {
                final String studentId = uniqueId("s-refconc-" + round + "-");
                final String attemptId = uniqueId("att-conc-" + round + "-");
                final String grade = uniqueId("grade-");
        final String pmd = uniqueId("pmd-");
                final String body = body(studentId, attemptId, grade);
                final CyclicBarrier barrier = new CyclicBarrier(2);

                final Callable<String> task = () -> {
                    final String key = uniqueId("k-");
                    barrier.await();
                    final MvcResult result = mockMvc.perform(request(body).header("Idempotency-Key", key))
                            .andReturn();
                    assertEquals(202, result.getResponse().getStatus());
                    return objectMapper.readTree(result.getResponse().getContentAsString())
                            .get("execution_id").asText();
                };

                final Future<String> first = executor.submit(task);
                final Future<String> second = executor.submit(task);

                assertEquals(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
                assertEquals(1, countJobs(attemptId));
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private String acceptedExecutionId(final MockHttpServletRequestBuilder request) throws Exception {
        final String response = mockMvc.perform(request)
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).get("execution_id").asText();
    }

    private String storedIdempotencyKey(final String executionId) {
        return jdbcTemplate.queryForObject(
                "SELECT idempotency_key FROM executions WHERE id = CAST(? AS uuid)", String.class, executionId);
    }

    /** An active profile like java21-junit under another id, copied column by column. */
    private void copyTheJunitProfileAs(final String id) {
        jdbcTemplate.execute("CREATE TABLE profile_copy_t3 AS SELECT * FROM grading_profile WHERE id = 'java21-junit'");
        try {
            jdbcTemplate.update("UPDATE profile_copy_t3 SET id = ?, display_name = 'Analysis (HU-12.3-T3)'", id);
            jdbcTemplate.update("INSERT INTO grading_profile SELECT * FROM profile_copy_t3");
        } finally {
            jdbcTemplate.execute("DROP TABLE profile_copy_t3");
        }
    }

    private int countJobs(final String attemptId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_job WHERE attempt_id = ?", Integer.class, attemptId);
    }

    private MockHttpServletRequestBuilder request(final String body) {
        return post(ENDPOINT).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String uniqueId(final String prefix) {
        return prefix + UUID.randomUUID().toString().substring(0, 8);
    }

    private static String body(final String studentId, final String attemptId, final String evaluationRef) {
        return body(studentId, attemptId, evaluationRef, "challenges/ej1");
    }

    private static String body(final String studentId, final String attemptId, final String evaluationRef,
                               final String testsPath) {
        return body(studentId, attemptId, evaluationRef, testsPath, "java21-junit");
    }

    private static String body(final String studentId, final String attemptId, final String evaluationRef,
                               final String testsPath, final String profileId) {
        return "{"
                + "\"profile_id\":\"" + profileId + "\","
                + "\"student_id\":\"" + studentId + "\","
                + "\"course_id\":\"course-1\","
                + "\"attempt_id\":\"" + attemptId + "\","
                + (evaluationRef == null ? "" : "\"evaluation_ref\":\"" + evaluationRef + "\",")
                + "\"source\":{\"repo\":\"tpi-org/student-1\",\"sha\":\"" + SHA_40 + "\"},"
                + "\"tests\":{\"repo\":\"tpi-org/private-tests\",\"sha\":\"" + SHA_40 + "\",\"path\":\"" + testsPath + "\"}"
                + "}";
    }
}
