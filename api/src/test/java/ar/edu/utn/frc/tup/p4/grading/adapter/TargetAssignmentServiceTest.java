package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;

import ar.edu.utn.frc.tup.p4.grading.adapter.controller.target.TargetAssignmentResponse;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.target.TargetOptionResponse;
import ar.edu.utn.frc.tup.p4.grading.domain.ChallengeTargetAssignment;
import ar.edu.utn.frc.tup.p4.grading.domain.TargetOption;
import ar.edu.utn.frc.tup.p4.grading.domain.port.ChallengeTargetAssignments;
import ar.edu.utn.frc.tup.p4.grading.domain.port.RealSubmissions;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TargetOptions;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import ar.edu.utn.frc.tup.p4.grading.domain.AssignmentLockedException;
import ar.edu.utn.frc.tup.p4.grading.domain.NoDefaultPipelineTargetException;
import ar.edu.utn.frc.tup.p4.grading.domain.TargetNotAssignableException;

/**
 * Unit tests for {@link TargetAssignmentService} with in-memory ports
 * (HU-10.3-T2).
 */
class TargetAssignmentServiceTest {

    private static final String TESTS_REPO = "utn-tpi/tests";
    private static final String TESTS_PATH = "tp1/grading.yml";

    private InMemoryTargetOptions targetOptions;
    private InMemoryAssignments assignments;
    private InMemoryRealSubmissions realSubmissions;
    private TargetAssignmentService service;

    @BeforeEach
    void setUp() {
        targetOptions = new InMemoryTargetOptions();
        assignments = new InMemoryAssignments();
        realSubmissions = new InMemoryRealSubmissions();
        final OrganizationContext organizationContext = mock(OrganizationContext.class);
        when(organizationContext.currentOrganizationId()).thenReturn(TestOrganizationIds.ORGANIZATION_ID);
        service = new TargetAssignmentService(targetOptions, assignments, realSubmissions, organizationContext);

        targetOptions.put(new TargetOption(
                1L, "Default GitHub Actions", PipelineTargetKind.GITHUB_ACTIONS, true, true));
        targetOptions.put(new TargetOption(
                3L, "Dedicated Jenkins", PipelineTargetKind.JENKINS, false, true));
    }

    @Test
    void returnsDefaultAsEffectiveTargetWhenNoAssignmentExists() {
        final TargetAssignmentResponse response = service.get(TESTS_REPO, TESTS_PATH);

        assertThat(response.testsRepo()).isEqualTo(TESTS_REPO);
        assertThat(response.testsPath()).isEqualTo(TESTS_PATH);
        assertThat(response.assignedTargetId()).isNull();
        assertThat(response.effectiveTargetId()).isEqualTo(1L);
        assertThat(response.locked()).isFalse();
        assertThat(response.lockReason()).isNull();
        assertThat(response.availableTargets()).containsExactly(
                new TargetOptionResponse(
                        1L, "Default GitHub Actions", "GITHUB_ACTIONS", true, true),
                new TargetOptionResponse(
                        3L, "Dedicated Jenkins", "JENKINS", false, true));
    }

    @Test
    void returnsAssignedTargetAsEffectiveWhenActiveAssignmentExists() {
        assignments.upsert(TESTS_REPO, TESTS_PATH, 3L, "teacher-1", TestOrganizationIds.ORGANIZATION_ID);

        final TargetAssignmentResponse response = service.get(TESTS_REPO, TESTS_PATH);

        assertThat(response.assignedTargetId()).isEqualTo(3L);
        assertThat(response.effectiveTargetId()).isEqualTo(3L);
        assertThat(response.availableTargets())
                .extracting(TargetOptionResponse::id)
                .containsExactly(1L, 3L);
    }

    @Test
    void includesInactiveAssignedTargetInAvailableTargetsSortedByIdWithActiveFalse() {
        targetOptions.put(new TargetOption(
                2L, "Legacy GitHub Actions", PipelineTargetKind.GITHUB_ACTIONS, false, false));
        assignments.upsert(TESTS_REPO, TESTS_PATH, 2L, "teacher-1", TestOrganizationIds.ORGANIZATION_ID);

        final TargetAssignmentResponse response = service.get(TESTS_REPO, TESTS_PATH);

        assertThat(response.assignedTargetId()).isEqualTo(2L);
        assertThat(response.effectiveTargetId()).isEqualTo(2L);
        assertThat(response.availableTargets()).containsExactly(
                new TargetOptionResponse(
                        1L, "Default GitHub Actions", "GITHUB_ACTIONS", true, true),
                new TargetOptionResponse(
                        2L, "Legacy GitHub Actions", "GITHUB_ACTIONS", false, false),
                new TargetOptionResponse(
                        3L, "Dedicated Jenkins", "JENKINS", false, true));
    }

    @Test
    void reportsLockedWithReasonWhenRealSubmissionsExistAndUnlockedOtherwise() {
        final TargetAssignmentResponse unlocked = service.get(TESTS_REPO, TESTS_PATH);
        assertThat(unlocked.locked()).isFalse();
        assertThat(unlocked.lockReason()).isNull();

        realSubmissions.addRealSubmission(TESTS_REPO, TESTS_PATH);

        final TargetAssignmentResponse locked = service.get(TESTS_REPO, TESTS_PATH);
        assertThat(locked.locked()).isTrue();
        assertThat(locked.lockReason())
                .isEqualTo(TargetAssignmentService.LOCK_REASON_EXISTING_REAL_SUBMISSIONS);
    }

    @Test
    void unknownTupleNeverRegisteredReturnsUnlockedDefaultAssignment() {
        final TargetAssignmentResponse response =
                service.get("utn-tpi/never-seen", "tp99/grading.yml");

        assertThat(response.testsRepo()).isEqualTo("utn-tpi/never-seen");
        assertThat(response.testsPath()).isEqualTo("tp99/grading.yml");
        assertThat(response.assignedTargetId()).isNull();
        assertThat(response.effectiveTargetId()).isEqualTo(1L);
        assertThat(response.locked()).isFalse();
        assertThat(response.lockReason()).isNull();
        assertThat(response.availableTargets()).hasSize(2);
    }

    @Test
    void assignPersistsWhenUnlockedAndTargetActive() {
        final TargetAssignmentResponse response = service.assign(
                TESTS_REPO, TESTS_PATH, 3L, "teacher-1");

        assertThat(response.assignedTargetId()).isEqualTo(3L);
        assertThat(response.effectiveTargetId()).isEqualTo(3L);
        assertThat(response.locked()).isFalse();
        assertThat(assignments.find(TESTS_REPO, TESTS_PATH, TestOrganizationIds.ORGANIZATION_ID))
                .hasValueSatisfying(assignment -> {
                    assertThat(assignment.pipelineTargetId()).isEqualTo(3L);
                    assertThat(assignment.assignedBy()).isEqualTo("teacher-1");
                });
    }

    @Test
    void assignNullDeletesExistingRow() {
        assignments.upsert(TESTS_REPO, TESTS_PATH, 3L, "teacher-1", TestOrganizationIds.ORGANIZATION_ID);

        final TargetAssignmentResponse response = service.assign(
                TESTS_REPO, TESTS_PATH, null, "teacher-1");

        assertThat(response.assignedTargetId()).isNull();
        assertThat(response.effectiveTargetId()).isEqualTo(1L);
        assertThat(assignments.find(TESTS_REPO, TESTS_PATH, TestOrganizationIds.ORGANIZATION_ID)).isEmpty();
    }

    @Test
    void assignIdempotentWithSameTarget() {
        assignments.upsert(TESTS_REPO, TESTS_PATH, 3L, "teacher-1", TestOrganizationIds.ORGANIZATION_ID);

        final TargetAssignmentResponse response = service.assign(
                TESTS_REPO, TESTS_PATH, 3L, "teacher-2");

        assertThat(response.assignedTargetId()).isEqualTo(3L);
        assertThat(response.effectiveTargetId()).isEqualTo(3L);
    }

    @Test
    void assignRejectsWith409WhenRealSubmissionExists() {
        realSubmissions.addRealSubmission(TESTS_REPO, TESTS_PATH);

        assertThatThrownBy(() -> service.assign(TESTS_REPO, TESTS_PATH, 3L, "teacher-1"))
                .isInstanceOf(AssignmentLockedException.class);
    }

    @Test
    void assignIdempotentRepetitionWhenLockedSucceedsWithoutWriting() {
        assignments.upsert(TESTS_REPO, TESTS_PATH, 3L, "teacher-1", TestOrganizationIds.ORGANIZATION_ID);
        realSubmissions.addRealSubmission(TESTS_REPO, TESTS_PATH);
        final int initialUpserts = assignments.upsertCalls;
        final int initialDeletes = assignments.deleteCalls;

        final TargetAssignmentResponse response = service.assign(
                TESTS_REPO, TESTS_PATH, 3L, "teacher-2");

        assertThat(response.assignedTargetId()).isEqualTo(3L);
        assertThat(response.locked()).isTrue();
        assertThat(assignments.upsertCalls).isEqualTo(initialUpserts);
        assertThat(assignments.deleteCalls).isEqualTo(initialDeletes);
        assertThat(assignments.find(TESTS_REPO, TESTS_PATH, TestOrganizationIds.ORGANIZATION_ID))
                .hasValueSatisfying(a -> assertThat(a.assignedBy()).isEqualTo("teacher-1"));
    }

    @Test
    void assignNullWhenLockedAndNoAssignmentExistsSucceedsWithoutWriting() {
        realSubmissions.addRealSubmission(TESTS_REPO, TESTS_PATH);
        final int initialUpserts = assignments.upsertCalls;
        final int initialDeletes = assignments.deleteCalls;

        final TargetAssignmentResponse response = service.assign(
                TESTS_REPO, TESTS_PATH, null, "teacher-1");

        assertThat(response.assignedTargetId()).isNull();
        assertThat(response.locked()).isTrue();
        assertThat(assignments.upsertCalls).isEqualTo(initialUpserts);
        assertThat(assignments.deleteCalls).isEqualTo(initialDeletes);
    }

    @Test
    void assignRejectsWith422WhenTargetInactive() {
        targetOptions.put(new TargetOption(
                2L, "Legacy GitHub Actions", PipelineTargetKind.GITHUB_ACTIONS, false, false));

        assertThatThrownBy(() -> service.assign(TESTS_REPO, TESTS_PATH, 2L, "teacher-1"))
                .isInstanceOf(TargetNotAssignableException.class);
    }

    @Test
    void assignRejectsWith422WhenTargetDoesNotExist() {
        assertThatThrownBy(() -> service.assign(TESTS_REPO, TESTS_PATH, 99L, "teacher-1"))
                .isInstanceOf(TargetNotAssignableException.class);
    }

    @Test
    void assignLockedTakesPrecedenceOverTargetInvalid() {
        realSubmissions.addRealSubmission(TESTS_REPO, TESTS_PATH);

        assertThatThrownBy(() -> service.assign(TESTS_REPO, TESTS_PATH, 99L, "teacher-1"))
                .isInstanceOf(AssignmentLockedException.class);
    }

    @Test
    void getTranslatesMissingDefaultTargetIntoDomainException() {
        targetOptions.clear();

        assertThatThrownBy(() -> service.get(TESTS_REPO, TESTS_PATH))
                .isInstanceOf(NoDefaultPipelineTargetException.class);
    }

    @Test
    void assignNullWithNoDefaultTargetTranslatesIntoDomainException() {
        targetOptions.clear();

        assertThatThrownBy(() -> service.assign(TESTS_REPO, TESTS_PATH, null, "teacher-1"))
                .isInstanceOf(NoDefaultPipelineTargetException.class);
    }

    @Test
    void assignmentCreatedWithUpperCaseIsFoundWithLowerCase() {
        service.assign("UTN-TPI/Tests", TESTS_PATH, 3L, "teacher-1");

        final TargetAssignmentResponse response = service.get(TESTS_REPO, TESTS_PATH);

        assertThat(response.assignedTargetId()).isEqualTo(3L);
        assertThat(response.testsRepo()).isEqualTo(TESTS_REPO);
    }

    @Test
    void assignmentCreatedWithLowerCaseIsFoundWithUpperCase() {
        service.assign(TESTS_REPO, TESTS_PATH, 3L, "teacher-1");

        final TargetAssignmentResponse response = service.get("UTN-TPI/TESTS", TESTS_PATH);

        assertThat(response.assignedTargetId()).isEqualTo(3L);
        assertThat(response.testsRepo()).isEqualTo(TESTS_REPO);
    }

    @Test
    void lockCheckSeesRealSubmissionsRegardlessOfCase() {
        realSubmissions.addRealSubmission(TESTS_REPO, TESTS_PATH);

        assertThat(service.get("UTN-TPI/Tests", TESTS_PATH).locked()).isTrue();
        assertThatThrownBy(() -> service.assign("UTN-TPI/Tests", TESTS_PATH, 3L, "teacher-1"))
                .isInstanceOf(AssignmentLockedException.class);
    }

    @Test
    void assignNullDeletesTheAssignmentRegardlessOfCase() {
        service.assign(TESTS_REPO, TESTS_PATH, 3L, "teacher-1");

        service.assign("UTN-TPI/Tests", TESTS_PATH, null, "teacher-1");

        assertThat(service.get(TESTS_REPO, TESTS_PATH).assignedTargetId()).isNull();
    }

    private static final class InMemoryTargetOptions implements TargetOptions {

        private final Map<Long, TargetOption> store = new HashMap<>();

        void put(final TargetOption option) {
            store.put(option.id(), option);
        }

        void clear() {
            store.clear();
        }

        @Override
        public List<TargetOption> findActiveOrderedById() {
            return store.values().stream()
                    .filter(TargetOption::active)
                    .sorted(Comparator.comparingLong(TargetOption::id))
                    .toList();
        }

        @Override
        public Optional<TargetOption> findById(final long id) {
            return Optional.ofNullable(store.get(id));
        }

        @Override
        public Optional<TargetOption> findDefault() {
            return store.values().stream()
                    .filter(option -> option.isDefault() && option.active())
                    .findFirst();
        }
    }

    private static final class InMemoryAssignments implements ChallengeTargetAssignments {

        private final Map<String, ChallengeTargetAssignment> store = new HashMap<>();
        private int upsertCalls;
        private int deleteCalls;

        @Override
        public Optional<ChallengeTargetAssignment> find(final String testsRepo, final String testsPath,
                                                         final UUID organizationId) {
            return Optional.ofNullable(store.get(key(testsRepo, testsPath, organizationId)));
        }

        @Override
        public ChallengeTargetAssignment upsert(final String testsRepo, final String testsPath,
                final long pipelineTargetId, final String assignedBy, final UUID organizationId) {
            upsertCalls++;
            final ChallengeTargetAssignment assignment = new ChallengeTargetAssignment(
                    testsRepo, testsPath, pipelineTargetId, assignedBy, OffsetDateTime.now());
            store.put(key(testsRepo, testsPath, organizationId), assignment);
            return assignment;
        }

        @Override
        public void delete(final String testsRepo, final String testsPath, final UUID organizationId) {
            deleteCalls++;
            store.remove(key(testsRepo, testsPath, organizationId));
        }

        private static String key(final String testsRepo, final String testsPath, final UUID organizationId) {
            return organizationId + "::" + testsRepo + "::" + testsPath;
        }
    }

    private static final class InMemoryRealSubmissions implements RealSubmissions {

        private final Set<String> scopesWithRealSubmissions = new HashSet<>();

        void addRealSubmission(final String testsRepo, final String testsPath) {
            scopesWithRealSubmissions.add(TestOrganizationIds.ORGANIZATION_ID + "::" + testsRepo + "::" + testsPath);
        }

        @Override
        public boolean existsFor(final String testsRepo, final String testsPath, final UUID organizationId) {
            return scopesWithRealSubmissions.contains(organizationId + "::" + testsRepo + "::" + testsPath);
        }
    }
}
