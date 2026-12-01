package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.security.TestTeacherIdentity;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
class ChallengeStatisticsIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String ENDPOINT = "/api/sandbox/grading/challenges/statistics";
    private static final String REPO = "utn-tpi/challenge-tests";
    private static final String PATH = "tp1/grading.yml";
    private static final String SHA = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6a1b2";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JdbcTemplate jdbc;

    private MockMvc mockMvc;

    @DynamicPropertySource
    static void datasourceProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
        jdbc.execute("DELETE FROM grading_job");
    }

    @Test
    @DisplayName("Aggregates real submissions, calculates rates/averages and excludes dry-runs")
    void aggregatesRealSubmissionsAndExcludesDryRuns() throws Exception {
        // Job 1: 100/100, 2 tests passed
        insertGradingJob(UUID.randomUUID(), "att-1", REPO, PATH, false, "COMPLETED", 100.0, 100.0,
                resultJson(testObj("s1", "com.Test1", "m1", "PASSED"), testObj("s1", "com.Test2", "m2", "PASSED")));

        // Job 2: 80/100, 1 passed, 1 failed (com.TestFail#m1)
        insertGradingJob(UUID.randomUUID(), "att-2", REPO, PATH, false, "COMPLETED", 80.0, 100.0,
                resultJson(testObj("s1", "com.Test1", "m1", "PASSED"), testObj("s1", "com.TestFail", "m1", "FAILED")));

        // Job 3: 40/100, 2 failed (com.TestFail#m1 and com.TestFail#m2)
        insertGradingJob(UUID.randomUUID(), "att-3", REPO, PATH, false, "COMPLETED", 40.0, 100.0,
                resultJson(testObj("s1", "com.TestFail", "m1", "FAILED"), testObj("s1", "com.TestFail", "m2", "ERROR")));

        // Job 4: In-flight / infra-failed without score
        insertGradingJob(UUID.randomUUID(), "att-4", REPO, PATH, false, "INFRA_FAILED", null, null, null);

        // Job 5: Dry-run submission (MUST BE EXCLUDED)
        insertGradingJob(UUID.randomUUID(), "att-5", REPO, PATH, true, "COMPLETED", 10.0, 100.0,
                resultJson(testObj("s1", "com.DryRunOnly", "m1", "FAILED")));

        // Job 6: Another challenge (MUST BE EXCLUDED)
        insertGradingJob(UUID.randomUUID(), "att-6", "other/repo", PATH, false, "COMPLETED", 100.0, 100.0,
                resultJson(testObj("s1", "com.Other", "m1", "PASSED")));

        // Query with default threshold 60.0%
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT)
                                .param("tests_repo", REPO)
                                .param("tests_path", PATH))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.tests_repo", is(REPO)))
                .andExpect(jsonPath("$.tests_path", is(PATH)))
                .andExpect(jsonPath("$.total_submissions", is(4)))
                .andExpect(jsonPath("$.graded_submissions", is(3)))
                .andExpect(jsonPath("$.approved_submissions", is(2)))
                .andExpect(jsonPath("$.approval_rate", is(0.6667)))
                .andExpect(jsonPath("$.average_score", is(73.33)))
                .andExpect(jsonPath("$.results_scanned", is(3)))
                .andExpect(jsonPath("$.results_window", is(1000)))
                .andExpect(jsonPath("$.most_failed_tests", hasSize(2)))
                .andExpect(jsonPath("$.most_failed_tests[0].class_name", is("com.TestFail")))
                .andExpect(jsonPath("$.most_failed_tests[0].method_name", is("m1")))
                .andExpect(jsonPath("$.most_failed_tests[0].failure_count", is(2)))
                .andExpect(jsonPath("$.most_failed_tests[1].class_name", is("com.TestFail")))
                .andExpect(jsonPath("$.most_failed_tests[1].method_name", is("m2")))
                .andExpect(jsonPath("$.most_failed_tests[1].failure_count", is(1)));
    }

    @Test
    @DisplayName("statistics aggregate only the submissions of the caller's organization")
    void aggregatesOnlyTheSubmissionsOfTheCallersOrganization() throws Exception {
        insertGradingJob(UUID.randomUUID(), "att-own", REPO, PATH, false, "COMPLETED", 100.0, 100.0, "{}");
        insertGradingJob(UUID.randomUUID(), "att-foreign", REPO, PATH, false, "COMPLETED", 10.0, 100.0, "{}");
        jdbc.update("UPDATE grading_job SET organization_id = ? WHERE attempt_id = 'att-foreign'",
                UUID.fromString("22222222-2222-4222-8222-222222222222"));

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT).param("tests_repo", REPO).param("tests_path", PATH))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total_submissions", is(1)))
                .andExpect(jsonPath("$.average_score", is(100.0)));
    }

    @Test
    @DisplayName("completed_submissions counts completed real jobs, excluding timeout and dry-run")
    void completedSubmissionsCountsOnlyCompletedRealJobs() throws Exception {
        insertGradingJob(UUID.randomUUID(), "att-completed", REPO, PATH, false, "COMPLETED", 50.0, 100.0, "{}");
        insertGradingJob(UUID.randomUUID(), "att-timeout", REPO, PATH, false, "TIMED_OUT", null, null, null);
        insertGradingJob(UUID.randomUUID(), "att-dry-run", REPO, PATH, true, "COMPLETED", 100.0, 100.0, "{}");

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT)
                                .param("tests_repo", REPO)
                                .param("tests_path", PATH))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total_submissions", is(2)))
                .andExpect(jsonPath("$.completed_submissions", is(1)));
    }

    @Test
    @DisplayName("tests_repo is case-insensitive: any capitalization returns the same figures in lower case")
    void testsRepoIsCaseInsensitive() throws Exception {
        insertGradingJob(UUID.randomUUID(), "att-case", REPO, PATH, false, "COMPLETED", 100.0, 100.0, "{}");

        for (final String queried : new String[] {REPO, "UTN-TPI/CHALLENGE-TESTS", "Utn-Tpi/Challenge-Tests"}) {
            mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                            get(ENDPOINT)
                                    .param("tests_repo", queried)
                                    .param("tests_path", PATH))
                            .accept(MediaType.APPLICATION_JSON))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.tests_repo", is(REPO)))
                    .andExpect(jsonPath("$.total_submissions", is(1)))
                    .andExpect(jsonPath("$.approved_submissions", is(1)));
        }
    }

    @Test
    @DisplayName("approval_rate divides by graded submissions: in-flight submissions do not lower it")
    void approvalRateIgnoresSubmissionsStillInFlight() throws Exception {
        for (int i = 0; i < 10; i++) {
            insertGradingJob(UUID.randomUUID(), "att-graded-" + i, REPO, PATH, false, "COMPLETED", 90.0, 100.0, "{}");
        }
        for (int i = 0; i < 30; i++) {
            insertGradingJob(UUID.randomUUID(), "att-flight-" + i, REPO, PATH, false, "RUNNING", null, null, null);
        }

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT)
                                .param("tests_repo", REPO)
                                .param("tests_path", PATH))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total_submissions", is(40)))
                .andExpect(jsonPath("$.graded_submissions", is(10)))
                .andExpect(jsonPath("$.approved_submissions", is(10)))
                .andExpect(jsonPath("$.approval_rate", is(1.0)));
    }

    @Test
    @DisplayName("approval_rate is null when no submission has been graded yet")
    void approvalRateIsNullWithoutGradedSubmissions() throws Exception {
        insertGradingJob(UUID.randomUUID(), "att-1", REPO, PATH, false, "PENDING", null, null, null);
        insertGradingJob(UUID.randomUUID(), "att-2", REPO, PATH, false, "INFRA_FAILED", null, null, null);

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT)
                                .param("tests_repo", REPO)
                                .param("tests_path", PATH))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total_submissions", is(2)))
                .andExpect(jsonPath("$.graded_submissions", is(0)))
                .andExpect(jsonPath("$.approval_rate", nullValue()))
                .andExpect(jsonPath("$.average_score", nullValue()));
    }

    @Test
    @DisplayName("most_failed_tests counts only FAILED and ERROR, not SKIPPED or NOT_RUN")
    void mostFailedTestsIgnoresSkippedAndNotRun() throws Exception {
        insertGradingJob(UUID.randomUUID(), "att-1", REPO, PATH, false, "COMPLETED", 50.0, 100.0,
                resultJson(testObj("s1", "com.T", "failed", "FAILED"),
                        testObj("s1", "com.T", "errored", "ERROR"),
                        testObj("s1", "com.T", "skipped", "SKIPPED"),
                        testObj("s1", "com.T", "notRun", "NOT_RUN"),
                        testObj("s1", "com.T", "passed", "PASSED")));

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT)
                                .param("tests_repo", REPO)
                                .param("tests_path", PATH))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.most_failed_tests", hasSize(2)))
                .andExpect(jsonPath("$.most_failed_tests[0].method_name", is("errored")))
                .andExpect(jsonPath("$.most_failed_tests[1].method_name", is("failed")));
    }

    @Test
    @DisplayName("With more results than the window, the ranking covers the newest ones and reports the window")
    void rankingReportsTheScanWindowWhenThereAreMoreResultsThanTheLimit() throws Exception {
        // The 5 oldest results fail com.Old; the 1000 newest fail com.New.
        insertBulkGradedJobs("old", 5, resultJson(testObj("s1", "com.Old", "m", "FAILED")));
        insertBulkGradedJobs("new", 1000, resultJson(testObj("s1", "com.New", "m", "FAILED")));

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT)
                                .param("tests_repo", REPO)
                                .param("tests_path", PATH))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total_submissions", is(1005)))
                .andExpect(jsonPath("$.graded_submissions", is(1005)))
                .andExpect(jsonPath("$.results_scanned", is(1000)))
                .andExpect(jsonPath("$.results_window", is(1000)))
                .andExpect(jsonPath("$.most_failed_tests", hasSize(1)))
                .andExpect(jsonPath("$.most_failed_tests[0].class_name", is("com.New")))
                .andExpect(jsonPath("$.most_failed_tests[0].failure_count", is(1000)));
    }

    @Test
    @DisplayName("Custom pass_threshold alters approved_submissions count and approval_rate")
    void customThresholdAltersApproval() throws Exception {
        // Job 1: 100/100
        insertGradingJob(UUID.randomUUID(), "att-1", REPO, PATH, false, "COMPLETED", 100.0, 100.0, "{}");
        // Job 2: 70/100
        insertGradingJob(UUID.randomUUID(), "att-2", REPO, PATH, false, "COMPLETED", 70.0, 100.0, "{}");

        // With threshold 80.0%, only Job 1 (100%) passes
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT)
                                .param("tests_repo", REPO)
                                .param("tests_path", PATH)
                                .param("pass_threshold", "80.0"))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total_submissions", is(2)))
                .andExpect(jsonPath("$.approved_submissions", is(1)))
                .andExpect(jsonPath("$.approval_rate", is(0.5000)))
                .andExpect(jsonPath("$.average_score", is(85.00)));
    }

    @Test
    @DisplayName("Zero submissions for challenge returns 200 with null metrics and empty failed tests list")
    void zeroSubmissionsReturns200WithEmptyStatistics() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT)
                                .param("tests_repo", "unknown/repo")
                                .param("tests_path", "unknown/grading.yml"))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total_submissions", is(0)))
                .andExpect(jsonPath("$.approved_submissions", is(0)))
                .andExpect(jsonPath("$.approval_rate", nullValue()))
                .andExpect(jsonPath("$.average_score", nullValue()))
                .andExpect(jsonPath("$.most_failed_tests", hasSize(0)));
    }

    @Test
    @DisplayName("idx_grading_job_challenge index serves the challenge query in PostgreSQL")
    void indexServesTheChallengeQuery() {
        insertGradingJob(UUID.randomUUID(), "att-idx", REPO, PATH, false, "COMPLETED", 100.0, 100.0, "{}");

        final String sql = "EXPLAIN (FORMAT TEXT) SELECT COUNT(*) FROM grading_job "
                + "WHERE tests_repo = '" + REPO + "' AND tests_path = '" + PATH + "' AND is_dry_run = false";

        jdbc.execute("SET enable_seqscan = OFF");
        try {
            final String plan = String.join("\n", jdbc.queryForList(sql, String.class));
            assertThat(plan).contains("idx_grading_job_challenge");
        } finally {
            jdbc.execute("SET enable_seqscan = ON");
        }
    }

    private void insertGradingJob(final UUID executionId,
                                  final String attemptId,
                                  final String testsRepo,
                                  final String testsPath,
                                  final boolean dryRun,
                                  final String state,
                                  final Double scoreEarned,
                                  final Double scoreMax,
                                  final String resultJson) {
        final String draftConfig = dryRun ? "{}" : null;
        final String configSha = dryRun ? "sha256" : null;
        jdbc.update("INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, score_earned, score_max, "
                        + "result, is_dry_run, draft_config, config_sha256, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/repo', ?, ?, ?, ?, 'java21-junit', ?, ?::numeric, ?::numeric, "
                        + "?::jsonb, ?, ?, ?, 1)",
                executionId, attemptId, SHA, testsRepo, SHA, testsPath, state, scoreEarned, scoreMax,
                resultJson, dryRun, draftConfig, configSha);
    }

    private void insertBulkGradedJobs(final String prefix, final int count, final String resultJson) {
        jdbc.update("INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, score_earned, score_max, "
                        + "result, is_dry_run, pipeline_target_id) "
                        + "SELECT '11111111-1111-4111-8111-111111111111', gen_random_uuid(), ? || '-' || n, 'owner/repo', ?, ?, ?, ?, 'java21-junit', "
                        + "'COMPLETED', 10, 100, ?::jsonb, false, 1 FROM generate_series(1, ?) AS n",
                prefix, SHA, REPO, SHA, PATH, resultJson, count);
    }

    private static String resultJson(final String... tests) {
        return "{\"status\":\"COMPLETED\",\"tests\":[" + String.join(",", tests) + "]}";
    }

    private static String testObj(final String suite, final String className, final String methodName, final String status) {
        return String.format("{\"suite\":\"%s\",\"class_name\":\"%s\",\"method_name\":\"%s\",\"status\":\"%s\"}",
                suite, className, methodName, status);
    }
}
