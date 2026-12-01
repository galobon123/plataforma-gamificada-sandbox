package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;

import ar.edu.utn.frc.tup.p4.grading.domain.ChallengeTargetAssignment;
import ar.edu.utn.frc.tup.p4.grading.domain.TargetOption;
import ar.edu.utn.frc.tup.p4.grading.domain.port.ChallengeTargetAssignments;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TargetOptions;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import java.util.List;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link PipelineTargetResolver} (HU-10.2-T2, HU-10.3-T3).
 */
class PipelineTargetResolverTest {

    private static final String REPO = "utn-tpi/tests";
    private static final String PATH = "tp1/grading.yml";
    private static final UUID ORG =
            UUID.fromString("00000000-0000-4000-8000-0000000000aa");

    private ChallengeTargetAssignments assignments;
    private TargetOptions targetOptions;
    private PipelineTargets pipelineTargets;
    private PipelineTargetResolver resolver;

    private final TargetOption defaultTarget =
            new TargetOption(1L, "Default", PipelineTargetKind.GITHUB_ACTIONS, true, true);
    private final TargetOption assignedTarget =
            new TargetOption(2L, "Target B", PipelineTargetKind.JENKINS, false, true);

    @BeforeEach
    void setUp() {
        assignments = mock(ChallengeTargetAssignments.class);
        targetOptions = mock(TargetOptions.class);
        pipelineTargets = mock(PipelineTargets.class);
        resolver = new PipelineTargetResolver(assignments, targetOptions, pipelineTargets);
    }

    @Test
    void resolvesAssignedActiveTargetOverDefault() {
        when(assignments.find(REPO, PATH, ORG)).thenReturn(Optional.of(
                new ChallengeTargetAssignment(REPO, PATH, 2L, "teacher-1", OffsetDateTime.now())));
        when(targetOptions.findById(2L)).thenReturn(Optional.of(assignedTarget));

        final TargetOption resolved = resolver.resolve(REPO, PATH, ORG);

        assertThat(resolved).isEqualTo(assignedTarget);
        verify(targetOptions, never()).findDefault();
    }

    @Test
    void looksUpTheAssignmentWithTheLowerCaseRepository() {
        when(assignments.find(REPO, PATH, ORG)).thenReturn(Optional.of(
                new ChallengeTargetAssignment(REPO, PATH, 2L, "teacher-1", OffsetDateTime.now())));
        when(targetOptions.findById(2L)).thenReturn(Optional.of(assignedTarget));

        assertThat(resolver.resolve("UTN-TPI/Tests", PATH, ORG)).isEqualTo(assignedTarget);
        assertThat(resolver.targetIdAtCreation("UTN-TPI/TESTS", PATH, ORG)).isEqualTo(2L);
    }

    @Test
    void resolvesDefaultWhenUnassigned() {
        when(assignments.find(REPO, PATH, ORG)).thenReturn(Optional.empty());
        when(targetOptions.findDefault()).thenReturn(Optional.of(defaultTarget));

        final TargetOption resolved = resolver.resolve(REPO, PATH, ORG);

        assertThat(resolved).isEqualTo(defaultTarget);
    }

    @Test
    void failsWhenAssignedTargetWasDeactivatedAfterAssignment() {
        final TargetOption inactiveAssigned =
                new TargetOption(2L, "Target B", PipelineTargetKind.JENKINS, false, false);
        when(assignments.find(REPO, PATH, ORG)).thenReturn(Optional.of(
                new ChallengeTargetAssignment(REPO, PATH, 2L, "teacher-1", OffsetDateTime.now())));
        when(targetOptions.findById(2L)).thenReturn(Optional.of(inactiveAssigned));

        assertThatThrownBy(() -> resolver.resolve(REPO, PATH, ORG))
                .isInstanceOf(NoPipelineTargetAvailableException.class)
                .hasMessageContaining("2");

        verify(targetOptions, never()).findDefault();
    }

    @Test
    void failsWhenAssignedTargetNoLongerExists() {
        when(assignments.find(REPO, PATH, ORG)).thenReturn(Optional.of(
                new ChallengeTargetAssignment(REPO, PATH, 99L, "teacher-1", OffsetDateTime.now())));
        when(targetOptions.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> resolver.resolve(REPO, PATH, ORG))
                .isInstanceOf(NoPipelineTargetAvailableException.class)
                .hasMessageContaining("99");

        verify(targetOptions, never()).findDefault();
    }

    @Test
    void failsWhenDefaultTargetIsNotActiveOrConfigured() {
        when(assignments.find(REPO, PATH, ORG)).thenReturn(Optional.empty());
        when(targetOptions.findDefault()).thenReturn(Optional.empty());

        assertThatThrownBy(() -> resolver.resolve(REPO, PATH, ORG))
                .isInstanceOf(NoPipelineTargetAvailableException.class)
                .hasMessageContaining("default");
    }

    @Test
    void storesDefaultTargetIdWhenUnassigned() {
        when(assignments.find(REPO, PATH, ORG)).thenReturn(Optional.empty());
        when(targetOptions.findDefault()).thenReturn(Optional.of(defaultTarget));

        final long targetId = resolver.targetIdAtCreation(REPO, PATH, ORG);

        assertThat(targetId).isEqualTo(1L);
    }

    @Test
    void storesAssignedTargetIdEvenWhenItWasDeactivated() {
        when(assignments.find(REPO, PATH, ORG)).thenReturn(Optional.of(
                new ChallengeTargetAssignment(REPO, PATH, 2L, "teacher-1", OffsetDateTime.now())));

        final long targetId = resolver.targetIdAtCreation(REPO, PATH, ORG);

        assertThat(targetId).isEqualTo(2L);
        verify(targetOptions, never()).findDefault();
        verify(targetOptions, never()).findById(2L);
    }

    @Test
    void failsAtCreationWhenThereIsNoActiveDefault() {
        when(assignments.find(REPO, PATH, ORG)).thenReturn(Optional.empty());
        when(targetOptions.findDefault()).thenReturn(Optional.empty());

        assertThatThrownBy(() -> resolver.targetIdAtCreation(REPO, PATH, ORG))
                .isInstanceOf(NoPipelineTargetAvailableException.class)
                .hasMessageContaining("default");
    }

    private PipelineTarget previousTarget(final PipelineTargetKind kind) {
        return new PipelineTarget(1L, "previous", kind, "org/tests", "workflow.yml", "main", null,
                "env:TOKEN", null, null, true, true, null, null, "test");
    }

    @Test
    void redispatchPicksTheFirstActiveTargetOfTheOtherKind() {
        when(pipelineTargets.findByJobId(7L))
                .thenReturn(Optional.of(previousTarget(PipelineTargetKind.GITHUB_ACTIONS)));
        final TargetOption secondActions =
                new TargetOption(3L, "Actions 2", PipelineTargetKind.GITHUB_ACTIONS, false, true);
        final TargetOption secondJenkins =
                new TargetOption(4L, "Jenkins 2", PipelineTargetKind.JENKINS, false, true);
        when(targetOptions.findActiveOrderedById())
                .thenReturn(List.of(defaultTarget, secondActions, assignedTarget, secondJenkins));

        assertThat(resolver.resolveOtherKind(7L)).isEqualTo(assignedTarget);
        verify(assignments, never()).find(REPO, PATH, ORG);
    }

    @Test
    void redispatchGoesFromJenkinsToActionsToo() {
        when(pipelineTargets.findByJobId(7L)).thenReturn(Optional.of(previousTarget(PipelineTargetKind.JENKINS)));
        when(targetOptions.findActiveOrderedById()).thenReturn(List.of(assignedTarget, defaultTarget));

        assertThat(resolver.resolveOtherKind(7L)).isEqualTo(defaultTarget);
    }

    @Test
    void redispatchIgnoresInactiveTargetsOfTheOtherKind() {
        // findActiveOrderedById never lists inactive targets; the resolver also re-checks the flag.
        final TargetOption inactiveJenkins =
                new TargetOption(2L, "Target B", PipelineTargetKind.JENKINS, false, false);
        when(pipelineTargets.findByJobId(7L))
                .thenReturn(Optional.of(previousTarget(PipelineTargetKind.GITHUB_ACTIONS)));
        when(targetOptions.findActiveOrderedById()).thenReturn(List.of(defaultTarget, inactiveJenkins));

        assertThatThrownBy(() -> resolver.resolveOtherKind(7L))
                .isInstanceOf(NoPipelineTargetAvailableException.class);
    }

    @Test
    void redispatchFailsWhenNoActiveTargetOfTheOtherKindExists() {
        when(pipelineTargets.findByJobId(7L))
                .thenReturn(Optional.of(previousTarget(PipelineTargetKind.GITHUB_ACTIONS)));
        when(targetOptions.findActiveOrderedById()).thenReturn(List.of(defaultTarget));

        assertThatThrownBy(() -> resolver.resolveOtherKind(7L))
                .isInstanceOf(NoPipelineTargetAvailableException.class)
                .hasMessageContaining("GITHUB_ACTIONS");
    }

    @Test
    void redispatchFailsWhenThePreviousTargetIsUnknown() {
        when(pipelineTargets.findByJobId(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> resolver.resolveOtherKind(7L))
                .isInstanceOf(NoPipelineTargetAvailableException.class)
                .hasMessageContaining("7");
    }
}
