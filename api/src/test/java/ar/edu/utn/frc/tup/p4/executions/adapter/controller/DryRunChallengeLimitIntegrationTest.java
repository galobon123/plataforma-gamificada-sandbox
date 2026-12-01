package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Acceptance integration tests for challenge dry-run limits (HU-9.4-T4).
 * Enforces rate limiting, in-flight checks, and challenge isolation
 * over PostgreSQL Testcontainers using a controllable {@link Clock}.
 */
@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
public class DryRunChallengeLimitIntegrationTest {

    /** Endpoint path for dry-run submissions. */
    private static final String ENDPOINT = "/api/sandbox/executions/dry-run";

    /** Valid 40-character commit sha. */
    private static final String SHA_40 = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    /** Valid initial instant for tests. */
    private static final Instant BASE_TIME = Instant.parse("2026-10-17T14:00:00Z");

    /** JSON error code field name. */
    private static final String JSON_ERROR_CODE = "$.code";

    /** Rate limited stable error code. */
    private static final String CODE_RATE_LIMITED = "SANDBOX_DRY_RUN_RATE_LIMITED";

    /** In-progress stable error code. */
    private static final String CODE_IN_PROGRESS = "SANDBOX_DRY_RUN_IN_PROGRESS";

    /** Valid draft grading.yml for testing. */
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

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(AbstractPostgresMigrationTest.IMAGE)
                    .withDatabaseName("sandbox_db")
                    .withUsername("sandbox_app")
                    .withPassword("app_secret");

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MutableClock clock;

    private MockMvc mockMvc;

    @DynamicPropertySource
    static void configureProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
    }

    @BeforeAll
    static void migrateDatabase() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .load()
                .migrate();
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(BASE_TIME);
        mockMvc = MockMvcBuilders
                .webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    void eleventhDryRunWithinWindowReturns429RateLimitedAndCreatesNoJob() throws Exception {
        final String repo = "docente/tests-" + randomId();
        final String path = "challenges/ej1";
        final String teacher = newTeacher();

        for (int i = 0; i < 10; i++) {
            final Instant jobTime = BASE_TIME.minus(Duration.ofMinutes(50 - i * 4));
            insertJob(UUID.randomUUID(), repo, path, "COMPLETED", true, jobTime);
        }

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40, repo, path)))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, matchesPattern("^[1-9][0-9]*$")))
                .andExpect(jsonPath(JSON_ERROR_CODE).value(CODE_RATE_LIMITED))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.params.retryAfterSeconds").isNumber())
                .andExpect(jsonPath("$.instance").value(ENDPOINT));

        assertThat(countDryRunJobs(repo, path)).isEqualTo(10L);
    }

    @Test
    void tenthDryRunWithinWindowIsAccepted() throws Exception {
        final String repo = "docente/tests-" + randomId();
        final String path = "challenges/ej1";
        final String teacher = newTeacher();

        for (int i = 0; i < 9; i++) {
            final Instant jobTime = BASE_TIME.minus(Duration.ofMinutes(45 - i * 4));
            insertJob(UUID.randomUUID(), repo, path, "COMPLETED", true, jobTime);
        }

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40, repo, path)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"));

        assertThat(countDryRunJobs(repo, path)).isEqualTo(10L);
    }

    @Test
    void secondDryRunWhileOneIsRunningReturns429InProgressAndCreatesNoJob() throws Exception {
        final String repo = "docente/tests-" + randomId();
        final String path = "challenges/ej1";
        final String teacher = newTeacher();

        insertJob(UUID.randomUUID(), repo, path, "RUNNING", true, BASE_TIME);

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40, repo, path)))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "30"))
                .andExpect(jsonPath(JSON_ERROR_CODE).value(CODE_IN_PROGRESS))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.params.retryAfterSeconds").value(30));

        assertThat(countDryRunJobs(repo, path)).isEqualTo(1L);
    }

    @Test
    void inFlightDryRunInPendingOrDispatchedAlsoBlocksWith429InProgress() throws Exception {
        final String repoPending = "docente/tests-" + randomId();
        final String repoDispatched = "docente/tests-" + randomId();
        final String path = "challenges/ej1";
        final String teacher = newTeacher();

        insertJob(UUID.randomUUID(), repoPending, path, "PENDING", true, BASE_TIME);
        insertJob(UUID.randomUUID(), repoDispatched, path, "DISPATCHED", true, BASE_TIME);

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40, repoPending, path)))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath(JSON_ERROR_CODE).value(CODE_IN_PROGRESS));

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40, repoDispatched, path)))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath(JSON_ERROR_CODE).value(CODE_IN_PROGRESS));

        assertThat(countDryRunJobs(repoPending, path)).isEqualTo(1L);
        assertThat(countDryRunJobs(repoDispatched, path)).isEqualTo(1L);
    }

    @Test
    void terminalDryRunDoesNotIncurInProgressBlock() throws Exception {
        final String repoCompleted = "docente/tests-" + randomId();
        final String repoFailed = "docente/tests-" + randomId();
        final String path = "challenges/ej1";
        final String teacher = newTeacher();

        insertJob(UUID.randomUUID(), repoCompleted, path, "COMPLETED", true, BASE_TIME);
        insertJob(UUID.randomUUID(), repoFailed, path, "INFRA_FAILED", true, BASE_TIME);

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40, repoCompleted, path)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"));

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40, repoFailed, path)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"));

        assertThat(countDryRunJobs(repoCompleted, path)).isEqualTo(2L);
        assertThat(countDryRunJobs(repoFailed, path)).isEqualTo(2L);
    }

    @Test
    void isolatedChallengeIsAcceptedWhileFirstIsRateLimitedAndRecoversAfterClockAdvance() throws Exception {
        final String repo1 = "docente/tests-" + randomId();
        final String repo2 = "docente/tests-" + randomId();
        final String path1 = "challenges/ej1";
        final String path2 = "challenges/ej2";
        final String teacher = newTeacher();

        for (int i = 0; i < 10; i++) {
            final Instant jobTime = BASE_TIME.minus(Duration.ofMinutes(50 - i * 4));
            insertJob(UUID.randomUUID(), repo1, path1, "COMPLETED", true, jobTime);
        }

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40, repo2, path2)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"));

        assertThat(countDryRunJobs(repo2, path2)).isEqualTo(1L);

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40, repo1, path1)))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath(JSON_ERROR_CODE).value(CODE_RATE_LIMITED));

        assertThat(countDryRunJobs(repo1, path1)).isEqualTo(10L);

        clock.advance(Duration.ofHours(1).plusSeconds(1));

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40, repo1, path1)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"));

        assertThat(countDryRunJobs(repo1, path1)).isEqualTo(11L);
    }

    @Test
    void realSubmissionsDoNotConsumeDryRunQuota() throws Exception {
        final String repo = "docente/tests-" + randomId();
        final String path = "challenges/ej1";
        final String teacher = newTeacher();

        for (int i = 0; i < 10; i++) {
            final Instant jobTime = BASE_TIME.minus(Duration.ofMinutes(50 - i * 4));
            insertJob(UUID.randomUUID(), repo, path, "COMPLETED", false, jobTime);
        }

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40, repo, path)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"));

        assertThat(countDryRunJobs(repo, path)).isEqualTo(1L);
    }

    @Test
    void unauthenticatedOrForbiddenRequestsRejectedBeforeRateLimitEvaluation() throws Exception {
        final String repo = "docente/tests-" + randomId();
        final String path = "challenges/ej1";

        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40, repo, path)))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post(ENDPOINT)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", "11111111-1111-4111-8111-111111111121")
                        .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40, repo, path)))
                .andExpect(status().isForbidden());

        assertThat(countDryRunJobs(repo, path)).isZero();
    }

    @Test
    void smokeTestDryRunLifecycleAndRateLimitRejection() throws Exception {
        final String repo = "docente/tests-" + randomId();
        final String path = "challenges/ej1";
        final String teacher = newTeacher();

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40, repo, path)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"));

        mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(VALID_CONFIG, SHA_40, repo, path)))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath(JSON_ERROR_CODE).value(CODE_IN_PROGRESS));
    }

    @Test
    void concurrentDryRunRequestsForSameChallengeAreSerializedAndOnlyOneAccepted() throws Exception {
        final String repo = "docente/tests-" + randomId();
        final String path = "challenges/concurrent";
        final String teacher1 = newTeacher();
        final String teacher2 = newTeacher();
        final String requestBody = body(VALID_CONFIG, SHA_40, repo, path);

        final int threads = 2;
        final ExecutorService executor = Executors.newFixedThreadPool(threads);
        final CountDownLatch readyLatch = new CountDownLatch(threads);
        final CountDownLatch startLatch = new CountDownLatch(1);
        final List<Future<MvcResult>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            final String teacher = i == 0 ? teacher1 : teacher2;
            futures.add(executor.submit(() -> {
                readyLatch.countDown();
                startLatch.await();
                return mockMvc.perform(asTeacher(post(ENDPOINT), teacher)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody))
                        .andReturn();
            }));
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();

        final List<Integer> statuses = new ArrayList<>();
        for (final Future<MvcResult> future : futures) {
            final MvcResult result = future.get(10, TimeUnit.SECONDS);
            final int status = result.getResponse().getStatus();
            statuses.add(status);
            if (status == 202) {
                assertThat(result.getResponse().getContentAsString()).contains("\"status\":\"QUEUED\"");
            } else if (status == 429) {
                assertThat(result.getResponse().getContentAsString()).contains(CODE_IN_PROGRESS);
                assertThat(result.getResponse().getHeader(HttpHeaders.RETRY_AFTER)).isEqualTo("30");
            }
        }
        executor.shutdown();

        assertThat(statuses).containsExactlyInAnyOrder(202, 429);
        assertThat(countDryRunJobs(repo, path)).isEqualTo(1L);
    }

    @Test
    void concurrentDryRunRequestsForDifferentChallengesAreBothAccepted() throws Exception {
        final String repo1 = "docente/tests-" + randomId();
        final String repo2 = "docente/tests-" + randomId();
        final String path = "challenges/concurrent-distinct";
        final String teacher1 = newTeacher();
        final String teacher2 = newTeacher();

        final int threads = 2;
        final ExecutorService executor = Executors.newFixedThreadPool(threads);
        final CountDownLatch readyLatch = new CountDownLatch(threads);
        final CountDownLatch startLatch = new CountDownLatch(1);
        final List<Future<MvcResult>> futures = new ArrayList<>();

        futures.add(executor.submit(() -> {
            readyLatch.countDown();
            startLatch.await();
            return mockMvc.perform(asTeacher(post(ENDPOINT), teacher1)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body(VALID_CONFIG, SHA_40, repo1, path)))
                    .andReturn();
        }));

        futures.add(executor.submit(() -> {
            readyLatch.countDown();
            startLatch.await();
            return mockMvc.perform(asTeacher(post(ENDPOINT), teacher2)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body(VALID_CONFIG, SHA_40, repo2, path)))
                    .andReturn();
        }));

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();

        for (final Future<MvcResult> future : futures) {
            final MvcResult result = future.get(10, TimeUnit.SECONDS);
            assertThat(result.getResponse().getStatus()).isEqualTo(202);
            assertThat(result.getResponse().getContentAsString()).contains("\"status\":\"QUEUED\"");
        }
        executor.shutdown();

        assertThat(countDryRunJobs(repo1, path)).isEqualTo(1L);
        assertThat(countDryRunJobs(repo2, path)).isEqualTo(1L);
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

    private long countDryRunJobs(final String repo, final String path) {
        final Long total = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_job WHERE tests_repo = ? "
                        + "AND tests_path = ? AND is_dry_run = true",
                Long.class, repo, path);
        return total == null ? 0L : total;
    }

    private String body(final String gradingConfig, final String sourceSha,
                        final String testsRepo, final String testsPath) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "grading_config", gradingConfig,
                "source", Map.of("repo", "docente/solucion", "sha", sourceSha),
                "tests", Map.of("repo", testsRepo, "sha", SHA_40, "path", testsPath)));
    }

    private static String randomId() {
        return UUID.randomUUID().toString().substring(0, 8);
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

    /**
     * Test configuration registering a primary {@link MutableClock}.
     */
    @TestConfiguration
    static class TestClockConfig {

        /**
         * @return mutable clock bean for Spring context.
         */
        @Bean
        @Primary
        public MutableClock mutableClock() {
            return new MutableClock(BASE_TIME);
        }
    }

    /**
     * Controllable {@link Clock} implementation for deterministic tests.
     */
    public static final class MutableClock extends Clock {

        private Instant currentInstant;

        /**
         * @param initial initial instant
         */
        public MutableClock(final Instant initial) {
            super();
            this.currentInstant = initial;
        }

        /**
         * Advances the clock by a duration.
         * @param duration amount of time to advance
         */
        public void advance(final Duration duration) {
            this.currentInstant = this.currentInstant.plus(duration);
        }

        /**
         * Sets an explicit instant.
         * @param instant new instant
         */
        public void setInstant(final Instant instant) {
            this.currentInstant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return currentInstant;
        }
    }
}
