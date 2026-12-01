package ar.edu.utn.frc.tup.p4.grading.domain.composition;

import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.config.ScoringMode;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.Compilation;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.NormalizedResult;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.NormalizedSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.ScoreResult;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.SuiteScore;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.SuiteState;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CompositionBridgeTest {

    private static final CompositionPlan PLAN = CompositionPlan.of(
            List.of("api-a", "api-b", "web-ui"), List.of("api-a", "web-ui"),
            orderedSuites());

    private static Map<String, String> orderedSuites() {
        final Map<String, String> suites = new LinkedHashMap<>();
        suites.put("a-basic", "api-a");
        suites.put("a-edge", "api-a");
        suites.put("ui-smoke", "web-ui");
        return suites;
    }

    private static SuiteScore score(final String id, final String earned, final String max) {
        return new SuiteScore(id, new BigDecimal(earned), new BigDecimal(max));
    }

    private static GradingSuite suite(final String id) {
        return new GradingSuite(id, id, 10, null, ScoringMode.PROPORTIONAL);
    }

    private static NormalizedSuite ran(final String id, final SuiteState state) {
        return new NormalizedSuite(id, state, List.of());
    }

    @Test
    @DisplayName("Component scores add up the suite scores the calculator already produced")
    void componentScoresComeFromTheExistingSuiteScores() {
        final ScoreResult result = new ScoreResult(new BigDecimal("17.50"), new BigDecimal("30"),
                List.of(score("a-basic", "10", "10"), score("a-edge", "2.50", "10"), score("ui-smoke", "5", "10")));

        final List<ComponentScore> scores = CompositionScoring.byComponent(PLAN, result);

        assertThat(scores).extracting(ComponentScore::componentId).containsExactly("api-a", "web-ui");
        assertThat(scores.get(0).earned()).isEqualByComparingTo("12.50");
        assertThat(scores.get(0).max()).isEqualByComparingTo("20");
        assertThat(scores.get(0).suiteIds()).containsExactly("a-basic", "a-edge");
        assertThat(scores.get(1).earned()).isEqualByComparingTo("5");
        assertThat(scores.get(1).max()).isEqualByComparingTo("10");
    }

    @Test
    @DisplayName("A support component never appears in the component scores")
    void supportComponentIsNotScored() {
        final ScoreResult result = new ScoreResult(BigDecimal.ZERO, new BigDecimal("30"),
                List.of(score("a-basic", "0", "10"), score("a-edge", "0", "10"), score("ui-smoke", "0", "10")));

        assertThat(CompositionScoring.byComponent(PLAN, result))
                .extracting(ComponentScore::componentId).doesNotContain("api-b");
    }

    @Test
    @DisplayName("A score for a suite the plan does not know, or without a plan suite, is refused")
    void scoreThatDoesNotMatchThePlanIsRefused() {
        final ScoreResult extra = new ScoreResult(BigDecimal.ZERO, BigDecimal.ZERO,
                List.of(score("a-basic", "0", "10"), score("a-edge", "0", "10"), score("ui-smoke", "0", "10"),
                        score("rogue", "0", "10")));
        final ScoreResult missing = new ScoreResult(BigDecimal.ZERO, BigDecimal.ZERO,
                List.of(score("a-basic", "0", "10")));

        assertThatThrownBy(() -> CompositionScoring.byComponent(PLAN, extra))
                .isInstanceOfSatisfying(InvalidCompositionPlanException.class,
                        e -> assertThat(e.violation()).isEqualTo(PlanViolation.SUITES_DO_NOT_MATCH_CONFIG));
        assertThatThrownBy(() -> CompositionScoring.byComponent(PLAN, missing))
                .isInstanceOfSatisfying(InvalidCompositionPlanException.class,
                        e -> assertThat(e.violation()).isEqualTo(PlanViolation.SUITES_DO_NOT_MATCH_CONFIG));
    }

    @Test
    @DisplayName("The plan must cover exactly the suites of grading.yml, the only owner of points")
    void planMustMatchTheGradingConfigSuites() {
        final GradingConfig same = new GradingConfig(1, "p", null, null,
                List.of(suite("a-basic"), suite("a-edge"), suite("ui-smoke")));
        final GradingConfig extra = new GradingConfig(1, "p", null, null,
                List.of(suite("a-basic"), suite("a-edge"), suite("ui-smoke"), suite("late")));
        final GradingConfig fewer = new GradingConfig(1, "p", null, null, List.of(suite("a-basic")));

        PlanConfigCheck.require(PLAN, same);

        assertThatThrownBy(() -> PlanConfigCheck.require(PLAN, extra))
                .isInstanceOfSatisfying(InvalidCompositionPlanException.class,
                        e -> assertThat(e.violation()).isEqualTo(PlanViolation.SUITES_DO_NOT_MATCH_CONFIG));
        assertThatThrownBy(() -> PlanConfigCheck.require(PLAN, fewer))
                .isInstanceOf(InvalidCompositionPlanException.class);
    }

    @Test
    @DisplayName("Every plan suite completed: the result can be graded")
    void completedSuitesAreGradable() {
        final NormalizedResult result = new NormalizedResult(Compilation.ok(), List.of(
                ran("a-basic", SuiteState.COMPLETED), ran("a-edge", SuiteState.COMPLETED),
                ran("ui-smoke", SuiteState.COMPLETED)), List.of());

        assertThat(CompositionGradeGate.assess(PLAN, result).gradable()).isTrue();
    }

    @Test
    @DisplayName("A missing or errored plan suite blocks the grade; it is never a partial grade or student fault")
    void infrastructureProblemBlocksTheGrade() {
        final NormalizedResult missing = new NormalizedResult(Compilation.ok(), List.of(
                ran("a-basic", SuiteState.COMPLETED), ran("ui-smoke", SuiteState.COMPLETED)), List.of());
        final NormalizedResult errored = new NormalizedResult(Compilation.ok(), List.of(
                ran("a-basic", SuiteState.COMPLETED), ran("a-edge", SuiteState.ERROR),
                ran("ui-smoke", SuiteState.COMPLETED)), List.of());

        final GradeReadiness absent = CompositionGradeGate.assess(PLAN, missing);
        final GradeReadiness failed = CompositionGradeGate.assess(PLAN, errored);

        assertThat(absent.reason()).isEqualTo(NotGradableReason.SUITE_NOT_EXECUTED);
        assertThat(failed.reason()).isEqualTo(NotGradableReason.SUITE_ERRORED);
        assertThat(absent.gradable()).isFalse();
        assertThat(NotGradableReason.values()).allMatch(r -> !r.studentFault());
    }

    @Test
    @DisplayName("Unknown compilation blocks the grade, a reported compilation failure keeps the v1 meaning")
    void compilationIsReadAsInV1() {
        final NormalizedResult unknown = new NormalizedResult(null, List.of(), List.of());
        final NormalizedResult failedBuild = new NormalizedResult(Compilation.failed(), List.of(), List.of());

        assertThat(CompositionGradeGate.assess(PLAN, unknown).reason())
                .isEqualTo(NotGradableReason.COMPILATION_UNKNOWN);
        assertThat(CompositionGradeGate.assess(PLAN, failedBuild).gradable()).isTrue();
    }

    @Test
    @DisplayName("A timeout or out-of-memory suite is a resource outcome scored as in v1, not an infrastructure block")
    void resourceOutcomesStayGradable() {
        final NormalizedResult result = new NormalizedResult(Compilation.ok(), List.of(
                ran("a-basic", SuiteState.TIMEOUT), ran("a-edge", SuiteState.OOM),
                ran("ui-smoke", SuiteState.COMPLETED)), List.of());

        assertThat(CompositionGradeGate.assess(PLAN, result).gradable()).isTrue();
    }

    @Test
    @DisplayName("v1 jobs are always claimable, with or without a declaration")
    void versionOneIsAlwaysClaimable() {
        assertThat(ManifestVersionGate.decide(1, null, false, false)).isEqualTo(ClaimDecision.CLAIM);
        assertThat(ManifestVersionGate.decide(1, java.util.Set.of(), false, false)).isEqualTo(ClaimDecision.CLAIM);
        assertThat(ManifestVersionGate.decide(1, java.util.Set.of(2), true, false)).isEqualTo(ClaimDecision.CLAIM);
    }

    @Test
    @DisplayName("A v2 job is claimable only when composition is enabled and the agent declares v2")
    void versionTwoNeedsFlagAndAgentCapability() {
        assertThat(ManifestVersionGate.decide(2, java.util.Set.of(1, 2), true, false)).isEqualTo(ClaimDecision.CLAIM);
        assertThat(ManifestVersionGate.decide(2, java.util.Set.of(1, 2), false, false))
                .isEqualTo(ClaimDecision.REFUSE_COMPOSITION_DISABLED);
        assertThat(ManifestVersionGate.decide(2, null, true, false)).isEqualTo(ClaimDecision.REFUSE_AGENT_UNSUPPORTED);
        assertThat(ManifestVersionGate.decide(2, java.util.Set.of(1), true, false))
                .isEqualTo(ClaimDecision.REFUSE_AGENT_UNSUPPORTED);
    }

    @Test
    @DisplayName("A v3 job is claimable only when per-component grading is enabled and the agent declares v3,"
            + " independent of the v2 composition flag")
    void versionThreeNeedsFlagAndAgentCapability() {
        assertThat(ManifestVersionGate.decide(3, java.util.Set.of(3), true, true)).isEqualTo(ClaimDecision.CLAIM);
        assertThat(ManifestVersionGate.decide(3, java.util.Set.of(3), false, true)).isEqualTo(ClaimDecision.CLAIM);
        assertThat(ManifestVersionGate.decide(3, java.util.Set.of(1, 2, 3), true, true))
                .isEqualTo(ClaimDecision.CLAIM);
        assertThat(ManifestVersionGate.decide(3, java.util.Set.of(2), true, true))
                .isEqualTo(ClaimDecision.REFUSE_AGENT_UNSUPPORTED);
        assertThat(ManifestVersionGate.decide(3, null, true, true)).isEqualTo(ClaimDecision.REFUSE_AGENT_UNSUPPORTED);
        assertThat(ManifestVersionGate.decide(3, java.util.Set.of(3), true, false))
                .isEqualTo(ClaimDecision.REFUSE_PER_COMPONENT_DISABLED);
    }

    @Test
    @DisplayName("An unknown manifest version is never claimed and no refusal is the student's fault")
    void unknownVersionIsRefused() {
        assertThat(ManifestVersionGate.decide(4, java.util.Set.of(1, 2, 3, 4), true, true))
                .isEqualTo(ClaimDecision.REFUSE_UNKNOWN_VERSION);
        assertThat(ManifestVersionGate.decide(0, null, true, true)).isEqualTo(ClaimDecision.REFUSE_UNKNOWN_VERSION);
        assertThat(ClaimDecision.values()).allMatch(d -> !d.studentFault());
    }
}
