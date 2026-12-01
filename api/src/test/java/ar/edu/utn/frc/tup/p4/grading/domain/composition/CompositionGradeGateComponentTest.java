package ar.edu.utn.frc.tup.p4.grading.domain.composition;

import ar.edu.utn.frc.tup.p4.grading.domain.scoring.Compilation;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.NormalizedResult;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.NormalizedSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.SuiteState;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Readiness is decided per graded component: each one gets its own outcome, so a runner failure of one component
 * is reported against that component and never hides behind a single suite-level reason.
 */
class CompositionGradeGateComponentTest {

    private static final CompositionPlan PLAN = CompositionPlan.of(
            List.of("api-a", "api-b", "web-ui"), List.of("api-a", "web-ui"), orderedSuites());

    private static Map<String, String> orderedSuites() {
        final Map<String, String> suites = new LinkedHashMap<>();
        suites.put("a-basic", "api-a");
        suites.put("a-edge", "api-a");
        suites.put("ui-smoke", "web-ui");
        return suites;
    }

    private static NormalizedSuite ran(final String id, final SuiteState state) {
        return new NormalizedSuite(id, state, List.of());
    }

    @Test
    @DisplayName("every graded component gets an outcome, in declaration order, and support components get none")
    void everyGradedComponentIsAssessed() {
        final NormalizedResult result = new NormalizedResult(Compilation.ok(), List.of(
                ran("a-basic", SuiteState.COMPLETED), ran("a-edge", SuiteState.COMPLETED),
                ran("ui-smoke", SuiteState.COMPLETED)), List.of());

        final GradeReadiness readiness = CompositionGradeGate.assess(PLAN, result);

        assertThat(readiness.gradable()).isTrue();
        assertThat(readiness.components()).extracting(ComponentReadiness::componentId)
                .containsExactly("api-a", "web-ui");
        assertThat(readiness.components()).allMatch(ComponentReadiness::ready);
        assertThat(readiness.notReady()).isEmpty();
    }

    @Test
    @DisplayName("a failure of one component is charged to that component only; the other stays ready")
    void oneComponentFailureIsReportedAgainstThatComponent() {
        final NormalizedResult result = new NormalizedResult(Compilation.ok(), List.of(
                ran("a-basic", SuiteState.COMPLETED), ran("a-edge", SuiteState.COMPLETED),
                ran("ui-smoke", SuiteState.ERROR)), List.of());

        final GradeReadiness readiness = CompositionGradeGate.assess(PLAN, result);

        assertThat(readiness.gradable()).isFalse();
        assertThat(readiness.reason()).isEqualTo(NotGradableReason.SUITE_ERRORED);
        assertThat(readiness.components()).containsExactly(
                new ComponentReadiness("api-a", null),
                new ComponentReadiness("web-ui", NotGradableReason.SUITE_ERRORED));
        assertThat(readiness.notReady()).extracting(ComponentReadiness::componentId).containsExactly("web-ui");
    }

    @Test
    @DisplayName("each not-ready component keeps its own reason")
    void eachComponentKeepsItsOwnReason() {
        final NormalizedResult result = new NormalizedResult(Compilation.ok(), List.of(
                ran("a-basic", SuiteState.COMPLETED), ran("ui-smoke", SuiteState.ERROR)), List.of());

        final GradeReadiness readiness = CompositionGradeGate.assess(PLAN, result);

        assertThat(readiness.components()).containsExactly(
                new ComponentReadiness("api-a", NotGradableReason.SUITE_NOT_EXECUTED),
                new ComponentReadiness("web-ui", NotGradableReason.SUITE_ERRORED));
        assertThat(readiness.reason()).isEqualTo(NotGradableReason.SUITE_NOT_EXECUTED);
    }

    @Test
    @DisplayName("an unknown compilation leaves every graded component not ready")
    void unknownCompilationBlocksEveryComponent() {
        final GradeReadiness readiness = CompositionGradeGate.assess(PLAN,
                new NormalizedResult(null, List.of(), List.of()));

        assertThat(readiness.components()).containsExactly(
                new ComponentReadiness("api-a", NotGradableReason.COMPILATION_UNKNOWN),
                new ComponentReadiness("web-ui", NotGradableReason.COMPILATION_UNKNOWN));
    }

    @Test
    @DisplayName("a reported compilation failure leaves every component ready: it is the student's outcome")
    void failedCompilationKeepsEveryComponentReady() {
        final GradeReadiness readiness = CompositionGradeGate.assess(PLAN,
                new NormalizedResult(Compilation.failed(), List.of(), List.of()));

        assertThat(readiness.gradable()).isTrue();
        assertThat(readiness.components()).hasSize(2).allMatch(ComponentReadiness::ready);
    }

    @Test
    @DisplayName("excused components in componentsWithoutSuites are ready even when reporting no suites or errored")
    void excusedComponentIsReadyWithoutSuites() {
        // Result has OK root compilation, web-ui reported suites, api-a reported nothing
        final NormalizedResult result = new NormalizedResult(Compilation.ok(), List.of(
                ran("ui-smoke", SuiteState.COMPLETED)), List.of());

        // Without excuse: api-a is SUITE_NOT_EXECUTED
        final GradeReadiness unexcused = CompositionGradeGate.assess(PLAN, result, Set.of());
        assertThat(unexcused.gradable()).isFalse();
        assertThat(unexcused.components()).containsExactly(
                new ComponentReadiness("api-a", NotGradableReason.SUITE_NOT_EXECUTED),
                new ComponentReadiness("web-ui", null));

        // With api-a excused: both components are ready
        final GradeReadiness excused = CompositionGradeGate.assess(PLAN, result, Set.of("api-a"));
        assertThat(excused.gradable()).isTrue();
        assertThat(excused.components()).containsExactly(
                new ComponentReadiness("api-a", null),
                new ComponentReadiness("web-ui", null));
    }
}
