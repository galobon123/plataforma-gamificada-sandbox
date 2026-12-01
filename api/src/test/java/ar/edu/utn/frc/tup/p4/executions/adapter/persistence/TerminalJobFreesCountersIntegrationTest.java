package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.executions.domain.port.QueueDepthPolicy;
import ar.edu.utn.frc.tup.p4.executions.domain.port.StudentExecutionLimitPolicy;
import ar.edu.utn.frc.tup.p4.grading.adapter.GradingJobService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Issue 196 end to end: a job that turns terminal frees its slot in the
 * per-student limit and in the queue depth, which both count QUEUED/RUNNING
 * rows of {@code executions}. Limit and depth are 2 to reach the cap fast.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TerminalJobFreesCountersIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String STUDENT = "student-196";
    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Autowired
    private GradingJobWriter writer;

    @Autowired
    private GradingJobService service;

    @Autowired
    private StudentExecutionLimitPolicy studentLimit;

    @Autowired
    private QueueDepthPolicy queueDepth;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void datasourceProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.defer-datasource-initialization", () -> "false");
        registry.add("app.execution.student-limit", () -> "2");
        registry.add("app.execution.max-queue-depth", () -> "2");
    }

    @BeforeEach
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM outbox_messages");
        jdbcTemplate.update("DELETE FROM grading_job");
        jdbcTemplate.update("DELETE FROM executions");
    }

    @Test
    void anInfraFailedJobFreesTheStudentSlotAndTheQueueDepth() {
        final long first = insertQueuedExecutionWithJob("PENDING");
        insertQueuedExecutionWithJob("PENDING");
        assertThat(studentLimit.checkLimit(STUDENT, null, null,
                TestOrganizationIds.ORGANIZATION_ID).isUnderLimit()).isFalse();
        assertThat(isQueueUnderLimit()).isFalse();

        writer.markInfraFailed(GradingJob.pending(first, executionIdOf(first)));

        assertThat(studentLimit.checkLimit(STUDENT, null, null,
                TestOrganizationIds.ORGANIZATION_ID).isUnderLimit()).isTrue();
        assertThat(isQueueUnderLimit()).isTrue();
    }

    @Test
    void anAcceptedResultFreesTheStudentSlotAndTheQueueDepth() {
        final long first = insertQueuedExecutionWithJob("RUNNING");
        insertQueuedExecutionWithJob("RUNNING");
        assertThat(studentLimit.checkLimit(STUDENT, null, null,
                TestOrganizationIds.ORGANIZATION_ID).isUnderLimit()).isFalse();

        service.acceptResult(first, "run-1", "{\"status\":\"COMPLETED\"}",
                new BigDecimal("8"), new BigDecimal("10"));

        assertThat(studentLimit.checkLimit(STUDENT, null, null,
                TestOrganizationIds.ORGANIZATION_ID).isUnderLimit()).isTrue();
        assertThat(isQueueUnderLimit()).isTrue();
    }

    @Test
    void aFailingTransactionLeavesNeitherTheJobNorTheExecutionHalfClosed() {
        final long jobId = insertQueuedExecutionWithJob("PENDING");
        final GradingJob job = GradingJob.pending(jobId, executionIdOf(jobId));
        job.markInfraFailed(Instant.now());

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            writer.markInfraFailed(job);
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT state FROM grading_job WHERE job_id = ?", String.class, jobId)).isEqualTo("PENDING");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM executions WHERE id = ?", String.class, executionIdOf(jobId)))
                .isEqualTo("QUEUED");
    }

    private boolean isQueueUnderLimit() {
        return Boolean.TRUE.equals(new TransactionTemplate(transactionManager)
                .execute(status -> queueDepth.isUnderLimit()));
    }

    private UUID executionIdOf(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT execution_id FROM grading_job WHERE job_id = ?", UUID.class, jobId);
    }

    private long insertQueuedExecutionWithJob(final String jobState) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, status) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', ?, 'course-1', ?, 'QUEUED')",
                executionId, STUDENT, "key-" + executionId);
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, claimed_run_id, "
                        + "claimed_run_attempt, claimed_at, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', ?, 'run-1', 1, now(), 1)",
                executionId, "attempt-" + executionId, SHA, SHA, jobState);
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?", Long.class, executionId);
    }
}
