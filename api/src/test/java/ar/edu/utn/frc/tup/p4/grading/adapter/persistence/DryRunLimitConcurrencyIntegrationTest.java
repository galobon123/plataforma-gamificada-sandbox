package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.adapter.DryRunApplicationService;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest.SourceRequest;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest.TestsRequest;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.DryRunRequest;
import ar.edu.utn.frc.tup.p4.executions.domain.ChallengeRef;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunLimitDecision;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunLimitPolicy;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunLimitRejectedException;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunRejectionCode;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Concurrency integration tests for challenge limit advisory locking (HU-9.4-T1).
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DryRunLimitConcurrencyIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "2222222222222222222222222222222222222222";
    private static final String REPO_A = "utn-frc/concurrent-a";
    private static final String PATH_A = "tp1/grading.yml";
    private static final ChallengeRef CHALLENGE_A = new ChallengeRef(REPO_A, PATH_A);

    private static final String REPO_B = "utn-frc/concurrent-b";
    private static final String PATH_B = "tp2/grading.yml";
    private static final ChallengeRef CHALLENGE_B = new ChallengeRef(REPO_B, PATH_B);

    private static final String VALID_CONFIG = """
            schemaVersion: 1
            profile: java21-junit
            suites:
              - id: basics
                name: Basics
                points: 100
                select: { classes: ["example.BasicTest"] }
                scoring: proportional
            """;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DryRunLimitPolicy policy;

    @Autowired
    private DryRunApplicationService applicationService;

    @Autowired
    private PlatformTransactionManager transactionManager;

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

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM grading_job");
    }

    @Test
    @DisplayName("Two concurrent requests on the same challenge leave exactly one job created")
    void twoConcurrentRequestsOnSameChallengeLeaveExactlyOneJob() throws Exception {
        final CountDownLatch start = new CountDownLatch(1);
        final CompletableFuture<DryRunRejectionCode> futureA = CompletableFuture.supplyAsync(() -> {
            await(start);
            return tryAccept(CHALLENGE_A);
        });
        final CompletableFuture<DryRunRejectionCode> futureB = CompletableFuture.supplyAsync(() -> {
            await(start);
            return tryAccept(CHALLENGE_A);
        });

        start.countDown();
        final DryRunRejectionCode rejectionA = futureA.get(10, TimeUnit.SECONDS);
        final DryRunRejectionCode rejectionB = futureB.get(10, TimeUnit.SECONDS);

        assertThat((rejectionA == null ? 1 : 0) + (rejectionB == null ? 1 : 0)).isEqualTo(1);
        assertThat(rejectionA == null ? rejectionB : rejectionA)
                .isEqualTo(DryRunRejectionCode.DRY_RUN_IN_PROGRESS);

        final Integer totalJobs = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_job WHERE tests_repo = ? AND tests_path = ?",
                Integer.class, REPO_A, PATH_A);
        assertThat(totalJobs).isEqualTo(1);
    }

    @Test
    @DisplayName("Allows the tenth dry-run and rejects the eleventh without inserting")
    void allowsTenthAndRejectsEleventhWithoutInserting() {
        for (int index = 0; index < 9; index++) {
            insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.COMPLETED.name(), true);
        }

        acceptAsTeacher(request(CHALLENGE_A), "teacher-tenth");
        jdbcTemplate.update("UPDATE grading_job SET state = 'COMPLETED' WHERE tests_repo = ? AND tests_path = ?",
                REPO_A, PATH_A);

        final DryRunRejectionCode rejection = tryAccept(CHALLENGE_A);

        assertThat(rejection).isEqualTo(DryRunRejectionCode.DRY_RUN_RATE_LIMITED);
        final Integer totalJobs = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_job WHERE tests_repo = ? AND tests_path = ?",
                Integer.class, REPO_A, PATH_A);
        assertThat(totalJobs).isEqualTo(10);
    }

    @Test
    @DisplayName("Two concurrent requests with different casings on same challenge leave exactly one job created")
    void twoConcurrentRequestsWithDifferentCasingsOnSameChallengeLeaveExactlyOneJob() throws Exception {
        final ChallengeRef challengeUpper = new ChallengeRef("UTN-FRC/Concurrent-A", PATH_A);
        final ChallengeRef challengeLower = new ChallengeRef("utn-frc/concurrent-a", PATH_A);

        final CountDownLatch start = new CountDownLatch(1);
        final CompletableFuture<DryRunRejectionCode> futureA = CompletableFuture.supplyAsync(() -> {
            await(start);
            return tryAccept(challengeUpper);
        });
        final CompletableFuture<DryRunRejectionCode> futureB = CompletableFuture.supplyAsync(() -> {
            await(start);
            return tryAccept(challengeLower);
        });

        start.countDown();
        final DryRunRejectionCode rejectionA = futureA.get(10, TimeUnit.SECONDS);
        final DryRunRejectionCode rejectionB = futureB.get(10, TimeUnit.SECONDS);

        assertThat((rejectionA == null ? 1 : 0) + (rejectionB == null ? 1 : 0)).isEqualTo(1);
        assertThat(rejectionA == null ? rejectionB : rejectionA)
                .isEqualTo(DryRunRejectionCode.DRY_RUN_IN_PROGRESS);

        final Integer totalJobs = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_job WHERE LOWER(tests_repo) = LOWER(?) AND tests_path = ?",
                Integer.class, REPO_A, PATH_A);
        assertThat(totalJobs).isEqualTo(1);
    }

    @Test
    @DisplayName("Window limit is shared across different casings of the same challenge repo")
    void windowLimitIsSharedAcrossDifferentCasings() {
        for (int index = 0; index < 9; index++) {
            insertJob(UUID.randomUUID(), REPO_A, PATH_A, GradingJobState.COMPLETED.name(), true);
        }

        // 10th request with lowercase repo is accepted
        acceptAsTeacher(request(new ChallengeRef("utn-frc/concurrent-a", PATH_A)), "teacher-tenth");
        jdbcTemplate.update("UPDATE grading_job SET state = 'COMPLETED' WHERE LOWER(tests_repo) = LOWER(?) AND tests_path = ?",
                REPO_A, PATH_A);

        // 11th request with all-caps repo must be rejected by window limit
        final DryRunRejectionCode rejection = tryAccept(new ChallengeRef("UTN-FRC/CONCURRENT-A", PATH_A));

        assertThat(rejection).isEqualTo(DryRunRejectionCode.DRY_RUN_RATE_LIMITED);
        final Integer totalJobs = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_job WHERE LOWER(tests_repo) = LOWER(?) AND tests_path = ?",
                Integer.class, REPO_A, PATH_A);
        assertThat(totalJobs).isEqualTo(10);
    }

    @Test
    @DisplayName("Two requests on distinct challenges proceed in parallel without blocking each other")
    void twoRequestsOnDistinctChallengesProceedInParallel() throws Exception {
        final TransactionTemplate tx = new TransactionTemplate(transactionManager);
        final CountDownLatch threadAHoldsLock = new CountDownLatch(1);
        final CountDownLatch releaseThreadA = new CountDownLatch(1);

        // Thread A holds lock on Challenge A
        final CompletableFuture<DryRunLimitDecision> futureA = CompletableFuture.supplyAsync(() ->
                tx.execute(status -> {
                    final DryRunLimitDecision decision = policy.evaluate(CHALLENGE_A, TestOrganizationIds.ORGANIZATION_ID);
                    threadAHoldsLock.countDown();
                    await(releaseThreadA);
                    return decision;
                }));

        assertThat(threadAHoldsLock.await(10, TimeUnit.SECONDS)).isTrue();

        // Thread B runs on Challenge B: must complete within 2 seconds without waiting for Thread A!
        final CompletableFuture<DryRunLimitDecision> futureB = CompletableFuture.supplyAsync(() ->
                tx.execute(status -> policy.evaluate(CHALLENGE_B, TestOrganizationIds.ORGANIZATION_ID)));

        final DryRunLimitDecision decisionB = futureB.get(2, TimeUnit.SECONDS);
        assertThat(decisionB.allowed()).isTrue();

        // Release Thread A
        releaseThreadA.countDown();
        final DryRunLimitDecision decisionA = futureA.get(10, TimeUnit.SECONDS);
        assertThat(decisionA.allowed()).isTrue();
    }

    private void insertJob(final UUID executionId, final String repo, final String path,
                           final String state, final boolean dryRun) {
        final Instant now = Instant.now();
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, is_dry_run, "
                        + "draft_config, config_sha256, created_at, updated_at, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/repo', ?, ?, ?, ?, 'java21-junit', ?, ?, ?, ?, ?, ?, 1)",
                executionId, executionId.toString(), SHA, repo, SHA, path, state, dryRun,
                dryRun ? "{}" : null, dryRun ? "c".repeat(64) : null,
                Timestamp.from(now), Timestamp.from(now));
    }

    /** Calls the service inside a request scope that carries the organization, as the gateway would. */
    private void acceptAsTeacher(final DryRunRequest request, final String teacherId) {
        final MockHttpServletRequest servletRequest = new MockHttpServletRequest("POST", "/api/sandbox/executions/dry-run");
        servletRequest.addHeader("X-Principal-Type", "user");
        servletRequest.addHeader("X-User-Id", teacherId);
        servletRequest.addHeader("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString());
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(servletRequest));
        try {
            applicationService.accept(request, teacherId);
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    private DryRunRejectionCode tryAccept(final ChallengeRef challenge) {
        try {
            acceptAsTeacher(request(challenge), "teacher-" + UUID.randomUUID());
            return null;
        } catch (DryRunLimitRejectedException exception) {
            return exception.getRejectionCode();
        }
    }

    private static DryRunRequest request(final ChallengeRef challenge) {
        return new DryRunRequest(VALID_CONFIG,
                new SourceRequest("teacher/solution", SHA),
                new TestsRequest(challenge.testsRepo(), SHA, challenge.testsPath()));
    }

    private static void await(final CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting", e);
        }
    }
}
