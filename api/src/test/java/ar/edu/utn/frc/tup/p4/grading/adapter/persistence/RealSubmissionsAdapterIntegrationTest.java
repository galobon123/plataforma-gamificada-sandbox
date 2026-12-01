package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.domain.ChallengeTargetAssignment;
import ar.edu.utn.frc.tup.p4.grading.domain.TargetOption;
import ar.edu.utn.frc.tup.p4.testbuilder.GradingInputsTestBuilder;
import ar.edu.utn.frc.tup.p4.testbuilder.GradingJobEntityTestBuilder;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for {@link RealSubmissionsAdapter},
 * {@link ChallengeTargetAssignmentsAdapter}, and {@link TargetOptionsAdapter}
 * against PostgreSQL (HU-10.3-T2).
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RealSubmissionsAdapterIntegrationTest extends AbstractPostgresMigrationTest {

    @Autowired
    private GradingJobRepository gradingJobs;

    @Autowired
    private ChallengeTargetAssignmentRepository assignmentRepository;

    @Autowired
    private PipelineTargetJpaRepository targetRepository;

    @Autowired
    private RealSubmissionsAdapter realSubmissions;

    @Autowired
    private ChallengeTargetAssignmentsAdapter assignments;

    @Autowired
    private TargetOptionsAdapter targetOptions;

    @DynamicPropertySource
    static void postgresProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform",
                () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.defer-datasource-initialization", () -> "false");
    }

    @BeforeEach
    void cleanTables() {
        assignmentRepository.deleteAll();
        gradingJobs.deleteAll();
    }

    @Test
    void realJobLocksTheMatchingTestsScope() {
        gradingJobs.saveAndFlush(GradingJobEntityTestBuilder.aGradingJobEntity()
                .withJobId(null)
                .withExecutionId(UUID.randomUUID())
                .withInputs(GradingInputsTestBuilder.aGradingInputs()
                        .withTestsRepo("utn-tpi/tests")
                        .withTestsPath("tp1/grading.yml")
                        .build())
                .withDryRun(false)
                .build());

        assertThat(realSubmissions.existsFor("utn-tpi/tests", "tp1/grading.yml",
                TestOrganizationIds.ORGANIZATION_ID)).isTrue();
    }

    @Test
    void realJobCreatedWithUpperCaseLocksTheScopeForAnyCapitalization() {
        gradingJobs.saveAndFlush(GradingJobEntityTestBuilder.aGradingJobEntity()
                .withJobId(null)
                .withExecutionId(UUID.randomUUID())
                .withInputs(GradingInputsTestBuilder.aGradingInputs()
                        .withTestsRepo("UTN-TPI/Tests")
                        .withTestsPath("tp1/grading.yml")
                        .build())
                .withDryRun(false)
                .build());

        assertThat(realSubmissions.existsFor("utn-tpi/tests", "tp1/grading.yml",
                TestOrganizationIds.ORGANIZATION_ID)).isTrue();
        assertThat(realSubmissions.existsFor("UTN-TPI/TESTS", "tp1/grading.yml",
                TestOrganizationIds.ORGANIZATION_ID)).isTrue();
    }

    @Test
    void assignmentUpsertedWithUpperCaseIsFoundAndDeletedWithLowerCaseAndTheOtherWayRound() {
        final TargetOption defaultTarget = targetOptions.findDefault().orElseThrow();

        final ChallengeTargetAssignment created = assignments.upsert(
                "UTN-TPI/Tests", "tp1/grading.yml", defaultTarget.id(), "teacher-1", TestOrganizationIds.ORGANIZATION_ID);

        assertThat(created.testsRepo()).isEqualTo("utn-tpi/tests");
        assertThat(assignments.find("utn-tpi/tests", "tp1/grading.yml", TestOrganizationIds.ORGANIZATION_ID)).isPresent();
        assertThat(assignments.find("UTN-TPI/TESTS", "tp1/grading.yml", TestOrganizationIds.ORGANIZATION_ID)).isPresent();

        assignments.upsert("utn-tpi/tests", "tp1/grading.yml", defaultTarget.id(), "teacher-2", TestOrganizationIds.ORGANIZATION_ID);
        assertThat(assignmentRepository.count()).isEqualTo(1);

        assignments.delete("Utn-Tpi/Tests", "tp1/grading.yml", TestOrganizationIds.ORGANIZATION_ID);
        assertThat(assignments.find("utn-tpi/tests", "tp1/grading.yml", TestOrganizationIds.ORGANIZATION_ID)).isEmpty();
    }

    @Test
    void dryRunJobDoesNotLockTestsScope() {
        gradingJobs.saveAndFlush(GradingJobEntityTestBuilder.aGradingJobEntity()
                .withJobId(null)
                .withExecutionId(UUID.randomUUID())
                .withInputs(GradingInputsTestBuilder.aGradingInputs()
                        .withTestsRepo("utn-tpi/tests")
                        .withTestsPath("tp1/grading.yml")
                        .build())
                .withDryRun(true)
                .build());

        assertThat(realSubmissions.existsFor("utn-tpi/tests", "tp1/grading.yml",
                TestOrganizationIds.ORGANIZATION_ID)).isFalse();
    }

    @Test
    void realJobForAnotherTupleDoesNotLockQueriedTuple() {
        gradingJobs.saveAndFlush(GradingJobEntityTestBuilder.aGradingJobEntity()
                .withJobId(null)
                .withExecutionId(UUID.randomUUID())
                .withAttemptId("attempt-001")
                .withInputs(GradingInputsTestBuilder.aGradingInputs()
                        .withTestsRepo("utn-tpi/tests")
                        .withTestsPath("tp2/grading.yml")
                        .build())
                .withDryRun(false)
                .build());
        gradingJobs.saveAndFlush(GradingJobEntityTestBuilder.aGradingJobEntity()
                .withJobId(null)
                .withExecutionId(UUID.randomUUID())
                .withAttemptId("attempt-002")
                .withInputs(GradingInputsTestBuilder.aGradingInputs()
                        .withTestsRepo("utn-tpi/other-tests")
                        .withTestsPath("tp1/grading.yml")
                        .build())
                .withDryRun(false)
                .build());

        assertThat(realSubmissions.existsFor("utn-tpi/tests", "tp1/grading.yml",
                TestOrganizationIds.ORGANIZATION_ID)).isFalse();
    }

    @Test
    void challengeTargetAssignmentsAdapterSupportsFindUpsertAndDelete() {
        final TargetOption defaultTarget = targetOptions.findDefault().orElseThrow();
        assertThat(assignments.find("utn-tpi/tests", "tp1/grading.yml", TestOrganizationIds.ORGANIZATION_ID)).isEmpty();

        final ChallengeTargetAssignment created = assignments.upsert(
                "utn-tpi/tests", "tp1/grading.yml", defaultTarget.id(), "teacher-1", TestOrganizationIds.ORGANIZATION_ID);
        assertThat(created.testsRepo()).isEqualTo("utn-tpi/tests");
        assertThat(created.testsPath()).isEqualTo("tp1/grading.yml");
        assertThat(created.pipelineTargetId()).isEqualTo(defaultTarget.id());
        assertThat(created.assignedBy()).isEqualTo("teacher-1");
        assertThat(created.assignedAt()).isNotNull();

        final PipelineTargetEntity secondTarget = targetRepository.saveAndFlush(
                newTargetEntity(
                        "Secondary target",
                        "utn-tpi/runner-2",
                        "env:GITHUB_ACTIONS_SECONDARY",
                        true));

        final ChallengeTargetAssignment updated = assignments.upsert(
                "utn-tpi/tests", "tp1/grading.yml", secondTarget.getId(), "admin-1", TestOrganizationIds.ORGANIZATION_ID);
        assertThat(updated.pipelineTargetId()).isEqualTo(secondTarget.getId());
        assertThat(updated.assignedBy()).isEqualTo("admin-1");

        final Optional<ChallengeTargetAssignment> found =
                assignments.find("utn-tpi/tests", "tp1/grading.yml", TestOrganizationIds.ORGANIZATION_ID);
        assertThat(found).isPresent();
        assertThat(found.get().pipelineTargetId()).isEqualTo(secondTarget.getId());

        assignments.delete("utn-tpi/tests", "tp1/grading.yml", TestOrganizationIds.ORGANIZATION_ID);
        assertThat(assignments.find("utn-tpi/tests", "tp1/grading.yml", TestOrganizationIds.ORGANIZATION_ID)).isEmpty();

        targetRepository.deleteById(secondTarget.getId());
    }

    @Test
    void targetOptionsAdapterReturnsActiveTargetsOrderedByIdAndFindsById() {
        final PipelineTargetEntity activeExtra = targetRepository.saveAndFlush(
                newTargetEntity(
                        "Active extra",
                        "utn-tpi/runner-extra",
                        "env:GITHUB_ACTIONS_EXTRA",
                        true));
        final PipelineTargetEntity inactiveTarget = targetRepository.saveAndFlush(
                newTargetEntity(
                        "Inactive target",
                        "utn-tpi/runner-inactive",
                        "env:GITHUB_ACTIONS_INACTIVE",
                        false));

        try {
            final List<TargetOption> active = targetOptions.findActiveOrderedById();
            assertThat(active).extracting(TargetOption::id)
                    .contains(activeExtra.getId())
                    .doesNotContain(inactiveTarget.getId())
                    .isSorted();

            assertThat(targetOptions.findById(inactiveTarget.getId()))
                    .isPresent()
                    .get()
                    .extracting(TargetOption::active)
                    .isEqualTo(false);
        } finally {
            targetRepository.deleteById(inactiveTarget.getId());
            targetRepository.deleteById(activeExtra.getId());
        }
    }

    private static PipelineTargetEntity newTargetEntity(
            final String name,
            final String repo,
            final String credentialRef,
            final boolean active) {
        final PipelineTargetEntity entity = new PipelineTargetEntity();
        entity.setName(name);
        entity.setKind("GITHUB_ACTIONS");
        entity.setRepo(repo);
        entity.setWorkflow("grade.yml");
        entity.setCredentialRef(credentialRef);
        entity.setDefaultTarget(false);
        entity.setActive(active);
        entity.setUpdatedAt(java.time.Instant.parse("2026-10-19T12:00:00Z"));
        return entity;
    }
}
