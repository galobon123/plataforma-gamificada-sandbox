package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prueba de {@link StudentExecutionLimitPolicyImpl} contra Postgres real (HU-12.1-T3).
 * El límite es por entregas simultáneas en vuelo (pares attempt_id, source_sha
 * con jobs en PENDING, DISPATCHED o RUNNING y NOT is_dry_run).
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class StudentExecutionLimitPolicyImplIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA_A = "1111111111111111111111111111111111111111";
    private static final String SHA_B = "2222222222222222222222222222222222222222";
    private static final String SHA_C = "3333333333333333333333333333333333333333";
    private static final String SHA_D = "4444444444444444444444444444444444444444";

    @Autowired
    private StudentExecutionLimitPolicyImpl policy;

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
        registry.add("app.execution.student-limit", () -> "3");
    }

    @BeforeEach
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM grading_job");
        jdbcTemplate.update("DELETE FROM executions");
    }

    @Test
    void onlyPendingDispatchedAndRunningJobsCountTowardTheLimit() {
        final String studentId = "student-terminal-states";
        insertJob(studentId, "att-1", SHA_A, "PENDING", false);
        insertJob(studentId, "att-2", SHA_B, "DISPATCHED", false);
        insertJob(studentId, "att-3", SHA_C, "COMPLETED", false);
        insertJob(studentId, "att-4", SHA_D, "INFRA_FAILED", false);

        // Con tope 3 y solo 2 entregas en vuelo (PENDING y DISPATCHED), todavía hay margen:
        assertThat(policy.checkLimit(studentId, null, null,
                TestOrganizationIds.ORGANIZATION_ID).isUnderLimit()).isTrue();
        final var underLimitResult = policy.checkLimit(studentId, null, null,
                TestOrganizationIds.ORGANIZATION_ID);
        assertThat(underLimitResult.isUnderLimit()).isTrue();
        assertThat(underLimitResult.inFlight()).isEqualTo(2L);
        assertThat(underLimitResult.limit()).isEqualTo(3);

        // Una tercera entrega en RUNNING lleva el conteo real a 3 y alcanza el tope:
        insertJob(studentId, "att-5", "5555555555555555555555555555555555555555", "RUNNING", false);
        assertThat(policy.checkLimit(studentId, null, null,
                TestOrganizationIds.ORGANIZATION_ID).isUnderLimit()).isFalse();
        final var atLimitResult = policy.checkLimit(studentId, null, null, TestOrganizationIds.ORGANIZATION_ID);
        assertThat(atLimitResult.isUnderLimit()).isFalse();
        assertThat(atLimitResult.inFlight()).isEqualTo(3L);
        assertThat(atLimitResult.limit()).isEqualTo(3);
    }

    @Test
    void fourJobsInFlightSameSubmissionAllowsNextEvaluation() {
        // Necesita relajar uq_grading_job_source_pair temporalmente hasta HU-12.2-T2
        jdbcTemplate.execute("DROP INDEX IF EXISTS uq_grading_job_source_pair");

        final String studentId = "student-multi-eval";
        final String attemptId = "att-same";
        final String sourceSha = SHA_A;

        // 4 jobs en vuelo para la misma entrega (mismo attempt, mismo sha)
        insertJob(studentId, attemptId, sourceSha, "PENDING", false);
        insertJob(studentId, attemptId, sourceSha, "DISPATCHED", false);
        insertJob(studentId, attemptId, sourceSha, "RUNNING", false);
        insertJob(studentId, attemptId, sourceSha, "RUNNING", false);

        // Con 4 jobs pero 1 sola entrega distinta, inFlight es 1:
        final var result = policy.checkLimit(studentId, attemptId, sourceSha,
                TestOrganizationIds.ORGANIZATION_ID);
        assertThat(result.isUnderLimit()).isTrue();
        assertThat(result.inFlight()).isEqualTo(1L);
        assertThat(result.limit()).isEqualTo(3);
        assertThat(policy.checkLimit(studentId, attemptId, sourceSha,
                TestOrganizationIds.ORGANIZATION_ID).isUnderLimit()).isTrue();
    }

    @Test
    void threeDistinctSubmissionsEnforceLimit() {
        final String studentId = "student-three-submissions";

        insertJob(studentId, "att-1", SHA_A, "RUNNING", false);
        insertJob(studentId, "att-2", SHA_B, "PENDING", false);
        insertJob(studentId, "att-3", SHA_C, "DISPATCHED", false);

        // Una nueva evaluación de una entrega YA en vuelo (att-1, SHA_A) se acepta y no consume cupo
        final var existingResult = policy.checkLimit(studentId, "att-1", SHA_A,
                TestOrganizationIds.ORGANIZATION_ID);
        assertThat(existingResult.isUnderLimit()).isTrue();
        assertThat(existingResult.inFlight()).isEqualTo(3L);

        // Una 4ta entrega distinta se rechaza con 429 (underLimit = false)
        final var fourthResult = policy.checkLimit(studentId, "att-4", SHA_D,
                TestOrganizationIds.ORGANIZATION_ID);
        assertThat(fourthResult.isUnderLimit()).isFalse();
        assertThat(fourthResult.inFlight()).isEqualTo(3L);
        assertThat(fourthResult.limit()).isEqualTo(3);
        assertThat(policy.checkLimit(studentId, "att-4", SHA_D,
                TestOrganizationIds.ORGANIZATION_ID).isUnderLimit()).isFalse();
    }

    @Test
    void dryRunsDoNotCountTowardStudentLimit() {
        final String studentId = "student-dry-runs";

        // Insertar dry-run jobs (is_dry_run = true con draft_config y config_sha256 requeridos por el check constraint)
        insertDryRunJob(studentId, "att-dry-1", SHA_A, "RUNNING");
        insertDryRunJob(studentId, "att-dry-2", SHA_B, "PENDING");
        insertDryRunJob(studentId, "att-dry-3", SHA_C, "DISPATCHED");

        // Los dry-runs no deben contar hacia el límite del alumno
        final var result = policy.checkLimit(studentId, null, null, TestOrganizationIds.ORGANIZATION_ID);
        assertThat(result.isUnderLimit()).isTrue();
        assertThat(result.inFlight()).isZero();
        assertThat(policy.checkLimit(studentId, null, null,
                TestOrganizationIds.ORGANIZATION_ID).isUnderLimit()).isTrue();
    }

    @Test
    void theCountIsScopedPerStudent() {
        final String studentA = "student-a";
        final String studentB = "student-b";

        insertJob(studentA, "att-a1", SHA_A, "RUNNING", false);
        insertJob(studentA, "att-a2", SHA_B, "PENDING", false);
        insertJob(studentA, "att-a3", SHA_C, "DISPATCHED", false);

        insertJob(studentB, "att-b1", SHA_A, "PENDING", false);

        assertThat(policy.checkLimit(studentA, null, null,
                TestOrganizationIds.ORGANIZATION_ID).isUnderLimit()).isFalse();
        assertThat(policy.checkLimit(studentB, null, null,
                TestOrganizationIds.ORGANIZATION_ID).isUnderLimit()).isTrue();
    }

    private void insertJob(final String studentId, final String attemptId, final String sourceSha,
                           final String jobState, final boolean isDryRun) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, status) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', ?, 'course-1', ?, 'RUNNING')",
                executionId, studentId, "key-" + executionId);
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, is_dry_run, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/repo', ?, 'owner/tests', 'testsha00000000000000000000000000000000', "
                        + "'challenges/ej1', 'java21-junit', ?, ?, 1)",
                executionId, attemptId, sourceSha, jobState, isDryRun);
    }

    private void insertDryRunJob(final String studentId, final String attemptId, final String sourceSha,
                                 final String jobState) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, status) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', ?, 'course-1', ?, 'RUNNING')",
                executionId, studentId, "key-" + executionId);
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, is_dry_run, draft_config, "
                        + "config_sha256, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/repo', ?, 'owner/tests', 'testsha00000000000000000000000000000000', "
                        + "'challenges/ej1', 'java21-junit', ?, true, 'draft-cfg', "
                        + "'0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef', 1)",
                executionId, attemptId, sourceSha, jobState);
    }
}
