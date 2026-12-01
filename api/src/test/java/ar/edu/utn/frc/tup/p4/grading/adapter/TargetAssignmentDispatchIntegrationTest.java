package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.executions.domain.port.GradingJobRegistry;
import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.ChallengeTargetAssignmentRepository;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.PipelineTargetEntity;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.PipelineTargetJpaRepository;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.grading.domain.port.ChallengeTargetAssignments;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PendingGradingJobs;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.usecase.PendingJobStep;
import ar.edu.utn.frc.tup.p4.grading.usecase.PipelineRouter;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TargetOptions;
import ar.edu.utn.frc.tup.p4.grading.usecase.PipelineTargetResolver;
import ar.edu.utn.frc.tup.p4.grading.usecase.RetryConfig;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobOutcomePorts;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobRetryPolicies;
import ar.edu.utn.frc.tup.p4.grading.usecase.RetryPolicy;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloader;
import ar.edu.utn.frc.tup.p4.grading.usecase.TestTarballs;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration test verifying challenge target assignment dispatch (HU-10.3-T3).
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TargetAssignmentDispatchIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String REPO = "utn-tpi/tests";
    private static final String PATH_DEFAULT = "tp1";
    private static final String PATH_ASSIGNED = "tp2";
    private static final UUID ORG_A = UUID.fromString("00000000-0000-4000-8000-0000000000a1");
    private static final UUID ORG_B = UUID.fromString("00000000-0000-4000-8000-0000000000b2");

    private static final String VALID_YAML = """
            schemaVersion: 1
            profile: java21-junit
            image: runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa
            suites:
              - id: basicos
                name: "Casos basicos"
                points: 100
                select: { classes: ["ej4.BasicTest"] }
                scoring: proportional
            """;

    @Autowired
    private GradingJobWriter writer;

    @Autowired
    private PendingGradingJobs pendingJobs;

    @Autowired
    private GradingJobRegistry registry;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private TargetOptions targetOptions;

    @Autowired
    private PipelineTargetJpaRepository targetRepository;

    @Autowired
    private ChallengeTargetAssignmentRepository assignmentRepository;

    @Autowired
    private ChallengeTargetAssignments challengeTargetAssignments;

    @Autowired
    private PipelineTargetResolver targetResolver;

    @Autowired
    private GradingJobRepository gradingJobRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PipelineTargets pipelineTargets;

    @DynamicPropertySource
    static void datasourceProperties(final org.springframework.test.context.DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.defer-datasource-initialization", () -> "false");
    }

    @BeforeEach
    void cleanState() {
        assignmentRepository.deleteAll();
        gradingJobRepository.deleteAll();
        targetRepository.deleteAll();
    }

    @Test
    void twoJobsWithDifferentTuplesDispatchToAssignedAndDefaultPipelines() {
        final PipelineTargetEntity defaultTarget = targetRepository.saveAndFlush(
                new PipelineTargetEntity(
                        null,
                        "Default Target",
                        "GITHUB_ACTIONS",
                        "utn-tpi/default",
                        "grade.yml",
                        "main",
                        null,
                        "env:ACTIONS_TOKEN",
                        null,
                        null,
                        true,
                        true,
                        null,
                        Instant.now(),
                        null));

        final PipelineTargetEntity targetB = targetRepository.saveAndFlush(
                new PipelineTargetEntity(
                        null,
                        "Secondary Target B",
                        "JENKINS",
                        "utn-tpi/secondary",
                        "grade.yml",
                        "main",
                        "https://jenkins.example.com",
                        "env:JENKINS_TOKEN",
                        null,
                        null,
                        true,
                        false,
                        null,
                        Instant.now(),
                        null));

        challengeTargetAssignments.upsert(REPO, PATH_ASSIGNED, targetB.getId(), "teacher-1", TestOrganizationIds.ORGANIZATION_ID);

        final long jobUnassigned = insertPendingJob(REPO, PATH_DEFAULT);
        final long jobAssigned = insertPendingJob(REPO, PATH_ASSIGNED);

        final byte[] tarball = makeTarball();
        final TarballDownloader downloader = new TarballDownloader(ref -> tarball);

        final FakeGradingPipeline actionsPipeline = new FakeGradingPipeline(PipelineTargetKind.GITHUB_ACTIONS);
        final FakeGradingPipeline jenkinsPipeline = new FakeGradingPipeline(PipelineTargetKind.JENKINS);

        final PendingJobStep step = new PendingJobStep(
                downloader,
                GradingProfileFixtures.parser(),
                new PipelineRouter(List.of(actionsPipeline, jenkinsPipeline), pipelineTargets),
                new PipelineTargetResolver(challengeTargetAssignments, targetOptions, pipelineTargets),
                new JobOutcomePorts(writer, () -> { }),
                new JobRetryPolicies(new RetryPolicy(new RetryConfig(3, Duration.ofSeconds(1), Duration.ofSeconds(30), 2)), new RetryPolicy(new RetryConfig(3, Duration.ofSeconds(1), Duration.ofSeconds(30), 2))),
                Clock.systemUTC());

        final GradingCoordinator coordinator =
                new GradingCoordinator(pendingJobs, step, transactionManager, 10);

        coordinator.runCycle();

        assertThat(actionsPipeline.runsLaunched()).isEqualTo(1);
        assertThat(jenkinsPipeline.runsLaunched()).isEqualTo(1);

        final Map<String, Object> rowUnassigned = row(jobUnassigned);
        assertThat(rowUnassigned).containsEntry("state", "DISPATCHED")
                .containsEntry("executor_kind", "GITHUB_ACTIONS");

        final Map<String, Object> rowAssigned = row(jobAssigned);
        assertThat(rowAssigned).containsEntry("state", "DISPATCHED")
                .containsEntry("executor_kind", "JENKINS");
    }

    @Test
    void jobWithDeactivatedAssignedTargetStaysPendingWithoutDischargingDefault() {
        targetRepository.saveAndFlush(
                new PipelineTargetEntity(
                        null,
                        "Default Target",
                        "GITHUB_ACTIONS",
                        "utn-tpi/default",
                        "grade.yml",
                        "main",
                        null,
                        "env:ACTIONS_TOKEN",
                        null,
                        null,
                        true,
                        true,
                        null,
                        Instant.now(),
                        null));

        final PipelineTargetEntity targetB = targetRepository.saveAndFlush(
                new PipelineTargetEntity(
                        null,
                        "Secondary Target B",
                        "JENKINS",
                        "utn-tpi/secondary",
                        "grade.yml",
                        "main",
                        "https://jenkins.example.com",
                        "env:JENKINS_TOKEN",
                        null,
                        null,
                        false,
                        false,
                        null,
                        Instant.now(),
                        null));

        challengeTargetAssignments.upsert(REPO, PATH_ASSIGNED, targetB.getId(), "teacher-1", TestOrganizationIds.ORGANIZATION_ID);
        final long jobAssigned = insertPendingJob(REPO, PATH_ASSIGNED);

        final byte[] tarball = makeTarball();
        final TarballDownloader downloader = new TarballDownloader(ref -> tarball);

        final FakeGradingPipeline actionsPipeline = new FakeGradingPipeline(PipelineTargetKind.GITHUB_ACTIONS);
        final FakeGradingPipeline jenkinsPipeline = new FakeGradingPipeline(PipelineTargetKind.JENKINS);

        final PendingJobStep step = new PendingJobStep(
                downloader,
                GradingProfileFixtures.parser(),
                new PipelineRouter(List.of(actionsPipeline, jenkinsPipeline), pipelineTargets),
                new PipelineTargetResolver(challengeTargetAssignments, targetOptions, pipelineTargets),
                new JobOutcomePorts(writer, () -> { }),
                new JobRetryPolicies(new RetryPolicy(new RetryConfig(3, Duration.ofSeconds(1), Duration.ofSeconds(30), 2)), new RetryPolicy(new RetryConfig(3, Duration.ofSeconds(1), Duration.ofSeconds(30), 2))),
                Clock.systemUTC());

        final GradingCoordinator coordinator =
                new GradingCoordinator(pendingJobs, step, transactionManager, 10);

        coordinator.runCycle();

        assertThat(actionsPipeline.runsLaunched()).isZero();
        assertThat(jenkinsPipeline.runsLaunched()).isZero();

        final Map<String, Object> row = row(jobAssigned);
        assertThat(row).containsEntry("state", "PENDING");
    }

    // #545: 10+ jobs without a destination used to be listed forever and starve the rest.
    @Test
    void jobsWithoutTargetArePartedAndDoNotStarveAJobOfAnotherChallenge() {
        targetRepository.saveAndFlush(newTarget("Default Target", "GITHUB_ACTIONS", true, true));
        final PipelineTargetEntity inactive = targetRepository.saveAndFlush(
                newTarget("Inactive B", "JENKINS", false, false));
        challengeTargetAssignments.upsert(REPO, PATH_ASSIGNED, inactive.getId(), "teacher-1", TestOrganizationIds.ORGANIZATION_ID);

        final List<Long> stuck = new java.util.ArrayList<>();
        for (int i = 0; i < 12; i++) {
            stuck.add(insertPendingJob(REPO, PATH_ASSIGNED));
        }
        final long healthy = insertPendingJob(REPO, PATH_DEFAULT);
        final FakeGradingPipeline actions = new FakeGradingPipeline(PipelineTargetKind.GITHUB_ACTIONS);
        final GradingCoordinator coordinator = coordinatorWith(actions);

        coordinator.runCycle();
        // The 10 oldest are the stuck ones and fill the first batch: they park. A full batch is drained at once, so
        // the second batch parks the last two and reaches the healthy one in the same cycle.
        assertThat(stuck).allSatisfy(id -> assertParked(id));
        assertThat(row(healthy)).containsEntry("state", "DISPATCHED");
        assertThat(actions.runsLaunched()).isEqualTo(1);
        final Object parkedUntil = row(stuck.get(0)).get("next_retry_at");

        // A parked job is not claimed again before its next_retry_at.
        coordinator.runCycle();
        assertThat(row(stuck.get(0))).containsEntry("next_retry_at", parkedUntil);
    }

    // #545: past the maximum age the job ends INFRA_FAILED and its execution leaves QUEUED.
    @Test
    void aJobWithoutTargetPastTheMaximumAgeEndsInfraFailedAndClosesItsExecution() {
        targetRepository.saveAndFlush(newTarget("Default Target", "GITHUB_ACTIONS", true, true));
        final PipelineTargetEntity inactive = targetRepository.saveAndFlush(
                newTarget("Inactive B", "JENKINS", false, false));
        challengeTargetAssignments.upsert(REPO, PATH_ASSIGNED, inactive.getId(), "teacher-1", TestOrganizationIds.ORGANIZATION_ID);
        final long jobId = insertPendingJob(REPO, PATH_ASSIGNED);
        jdbcTemplate.update("UPDATE grading_job SET created_at = now() - INTERVAL '2 hours' WHERE job_id = ?", jobId);

        coordinatorWith(new FakeGradingPipeline(PipelineTargetKind.GITHUB_ACTIONS)).runCycle();

        assertThat(row(jobId)).containsEntry("state", "INFRA_FAILED");
        assertThat(jdbcTemplate.queryForObject("SELECT e.status FROM executions e JOIN grading_job j "
                + "ON j.execution_id = e.id WHERE j.job_id = ?", String.class, jobId)).isNotEqualTo("QUEUED");
    }

    @Test
    void anAssignmentOnlyRoutesTheJobsOfItsOwnOrganization() {
        final PipelineTargetEntity defaultTarget =
                targetRepository.saveAndFlush(newTarget("Default Target", "GITHUB_ACTIONS", true, true));
        final PipelineTargetEntity assigned =
                targetRepository.saveAndFlush(newTarget("Org A Target", "JENKINS", true, false));
        challengeTargetAssignments.upsert(REPO, PATH_ASSIGNED, assigned.getId(), "teacher-1", ORG_A);
        // Only jobs of an active organization are claimed for dispatch.
        for (final UUID organizationId : List.of(ORG_A, ORG_B)) {
            jdbcTemplate.update("INSERT INTO organization_status (organization_id, status) VALUES (?, 'ACTIVE') "
                    + "ON CONFLICT (organization_id) DO NOTHING", organizationId);
        }

        final long jobA = insertThroughRegistry(ORG_A, null);
        final long jobAWithRef = insertThroughRegistry(ORG_A, "ref-1");
        final long jobB = insertThroughRegistry(ORG_B, null);
        final long jobBWithRef = insertThroughRegistry(ORG_B, "ref-1");

        assertThat(List.of(jobA, jobAWithRef, jobB, jobBWithRef)).extracting(id -> row(id).get("pipeline_target_id"))
                .containsExactly(assigned.getId(), assigned.getId(), defaultTarget.getId(), defaultTarget.getId());

        final FakeGradingPipeline actions = new FakeGradingPipeline(PipelineTargetKind.GITHUB_ACTIONS);
        final FakeGradingPipeline jenkins = new FakeGradingPipeline(PipelineTargetKind.JENKINS);
        final byte[] tarball = makeTarball();
        final RetryPolicy policy = new RetryPolicy(
                new RetryConfig(3, Duration.ofSeconds(1), Duration.ofSeconds(30), 2));
        new GradingCoordinator(pendingJobs, new PendingJobStep(new TarballDownloader(ref -> tarball),
                GradingProfileFixtures.parser(), new PipelineRouter(List.of(actions, jenkins), pipelineTargets),
                new PipelineTargetResolver(challengeTargetAssignments, targetOptions, pipelineTargets),
                new JobOutcomePorts(writer, () -> { }), new JobRetryPolicies(policy, policy), Clock.systemUTC()),
                transactionManager, 10).runCycle();

        assertThat(jenkins.runsLaunched()).isEqualTo(2);
        assertThat(actions.runsLaunched()).isEqualTo(2);
        assertThat(row(jobAWithRef)).containsEntry("executor_kind", "JENKINS");
        assertThat(row(jobBWithRef)).containsEntry("executor_kind", "GITHUB_ACTIONS");
    }

    private long insertThroughRegistry(final UUID organizationId, final String evaluationRef) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (id, organization_id, profile_id, student_id, course_id, idempotency_key, "
                        + "status) VALUES (?, ?, 'java21-junit', 'student-1', 'course-1', ?, 'QUEUED')",
                executionId, organizationId, "key-" + executionId);
        final GradingInputs inputs = new GradingInputs(
                new RepoRef("owner/app", SHA), new RepoRef(REPO, SHA), PATH_ASSIGNED);
        final String attemptId = "attempt-" + UUID.randomUUID();
        if (evaluationRef == null) {
            registry.insertPendingJob(executionId, attemptId, "java21-junit", inputs, organizationId);
        } else {
            registry.insertPendingJob(executionId, attemptId, "java21-junit", inputs, evaluationRef, organizationId);
        }
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?", Long.class, executionId);
    }

    private void assertParked(final long jobId) {
        final Map<String, Object> parked = row(jobId);
        assertThat(parked).containsEntry("state", "PENDING")
                .containsEntry("retry_count", 0).containsEntry("dispatch_retry_count", 0);
        assertThat(((java.sql.Timestamp) parked.get("next_retry_at")).toInstant()).isAfter(Instant.now());
    }

    private GradingCoordinator coordinatorWith(final FakeGradingPipeline actions) {
        final byte[] tarball = makeTarball();
        final RetryPolicy policy = new RetryPolicy(
                new RetryConfig(3, Duration.ofSeconds(1), Duration.ofSeconds(30), 2));
        final PendingJobStep step = new PendingJobStep(new TarballDownloader(ref -> tarball),
                GradingProfileFixtures.parser(),
                new PipelineRouter(List.of(actions), pipelineTargets),
                new PipelineTargetResolver(challengeTargetAssignments, targetOptions, pipelineTargets),
                new JobOutcomePorts(writer, () -> { }), new JobRetryPolicies(policy, policy),
                Clock.systemUTC());
        return new GradingCoordinator(pendingJobs, step, transactionManager, 10);
    }

    private static PipelineTargetEntity newTarget(final String name, final String kind, final boolean active,
                                                  final boolean isDefault) {
        return new PipelineTargetEntity(null, name, kind, "utn-tpi/" + name.replace(' ', '-'), "grade.yml",
                "main", "JENKINS".equals(kind) ? "https://jenkins.example.com" : null,
                "env:" + kind + "_TOKEN", null, null, active, isDefault, null, Instant.now(), null);
    }

    private byte[] makeTarball() {
        final Map<String, String> entries = new LinkedHashMap<>();
        entries.put("owner-tests/tp1/grading.yml", VALID_YAML);
        entries.put("owner-tests/tp2/grading.yml", VALID_YAML);
        entries.put("owner-tests/tp1/Test.java", "class Test {}");
        entries.put("owner-tests/tp2/Test.java", "class Test {}");
        return TestTarballs.tarGz(entries);
    }

    private long insertPendingJob(final String testsRepo, final String testsPath) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, status) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', 'student-1', 'course-1', ?, 'QUEUED')",
                executionId, "key-" + executionId);

        final String attemptId = "attempt-" + UUID.randomUUID();
        final long targetId = targetResolver.targetIdAtCreation(testsRepo, testsPath,
                TestOrganizationIds.ORGANIZATION_ID);
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, is_dry_run, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, ?, 'owner/app', ?, ?, ?, ?, 'java21-junit', 'PENDING', false, ?)",
                executionId, attemptId, SHA, testsRepo, SHA, testsPath, targetId);

        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?", Long.class, executionId);
    }

    private Map<String, Object> row(final long jobId) {
        return jdbcTemplate.queryForMap("SELECT * FROM grading_job WHERE job_id = ?", jobId);
    }
}
