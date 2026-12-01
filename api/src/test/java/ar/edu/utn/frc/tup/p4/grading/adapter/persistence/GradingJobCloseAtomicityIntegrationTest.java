package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionCloser;
import ar.edu.utn.frc.tup.p4.grading.adapter.GradingJobService;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Issue 196 against real PostgreSQL: a job write and the close of the
 * execution are one transaction. When the close fails, the job write is
 * rolled back, both for INFRA_FAILED and for the acceptance of a result.
 *
 * <p>The failing closer is injected with a {@code @TestConfiguration} +
 * {@code @Primary} because the repo does not use {@code @MockBean}.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GradingJobCloseAtomicityIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final Instant WHEN = Instant.parse("2026-10-08T12:00:00Z");

    @Autowired
    private GradingJobWriter writer;

    @Autowired
    private GradingJobService service;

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
    }

    @BeforeEach
    void cleanTable() {
        jdbcTemplate.update("DELETE FROM outbox_messages");
        jdbcTemplate.update("DELETE FROM grading_job");
        jdbcTemplate.update("DELETE FROM executions");
    }

    @Test
    void aFailingCloseRollsBackTheJobWrite() {
        final long jobId = insertPendingJob();
        final GradingJob job = GradingJob.pending(jobId, UUID.randomUUID());
        job.markInfraFailed(WHEN);

        assertThatThrownBy(() -> writer.markInfraFailed(job))
                .isInstanceOf(IllegalStateException.class);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT state FROM grading_job WHERE job_id = ?", String.class, jobId))
                .isEqualTo("PENDING");
    }

    @Test
    void aFailingCloseRollsBackTheAcceptedResult() {
        final long jobId = insertRunningJob("run-1");

        assertThatThrownBy(() -> service.acceptResult(jobId, "run-1", "{\"status\":\"COMPLETED\"}",
                new BigDecimal("85"), new BigDecimal("100")))
                .isInstanceOf(IllegalStateException.class);

        assertThat(jdbcTemplate.queryForMap(
                "SELECT state, result, completed_at FROM grading_job WHERE job_id = ?", jobId))
                .containsEntry("state", "RUNNING")
                .containsEntry("result", null)
                .containsEntry("completed_at", null);
    }

    private long insertRunningJob(final String claimedRunId) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, claimed_run_id, "
                        + "claimed_run_attempt, claimed_at, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, 'attempt-2', 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', 'RUNNING', ?, 1, now(), 1)",
                executionId, SHA, SHA, claimedRunId);
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?::uuid", Long.class, executionId);
    }

    private long insertPendingJob() {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, 'attempt-1', 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', 'PENDING', 1)",
                executionId, SHA, SHA);
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?::uuid", Long.class, executionId);
    }

    @TestConfiguration
    static class FailingCloserConfiguration {

        @Bean
        @Primary
        ExecutionCloser failingCloser() {
            return new FailingCloser();
        }
    }

    private static final class FailingCloser implements ExecutionCloser {

        @Override
        public int closeByJob(final long jobId, final ExecutionStatus status) {
            throw new IllegalStateException("close failed");
        }
    }
}
