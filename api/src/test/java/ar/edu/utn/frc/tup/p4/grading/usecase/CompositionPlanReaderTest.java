package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.InvalidCompositionPlanException;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.PlanViolation;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.config.ScoringMode;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The composition plan of a job comes from its persisted inputs only: {@code tests/composition-evaluation.json}
 * inside the stored tests tarball (Practical's private evaluation) and {@code suite_to_component} of the stored
 * grading_config. Neither present is the v1 job; one without the other fails closed.
 */
class CompositionPlanReaderTest {

    private static final String EVALUATION = """
            {"composition_version": 2, "selected_components": ["api-a", "web-ui"],
             "components": [{"component_id": "api-a", "hidden_tests": [{"id": "h1", "task": "test",
               "path": "tests/components/api-a/H1.java"}]},
              {"component_id": "web-ui", "hidden_tests": []}]}
            """;

    private static GradingConfig config(final Map<String, String> suiteToComponent) {
        return new GradingConfig(1, "java21-junit", null, null, List.of(
                new GradingSuite("a-basic", "A", 60, null, ScoringMode.PROPORTIONAL),
                new GradingSuite("ui-smoke", "UI", 40, null, ScoringMode.PROPORTIONAL)), List.of(), suiteToComponent);
    }

    private static Map<String, String> tagged() {
        final Map<String, String> map = new LinkedHashMap<>();
        map.put("a-basic", "api-a");
        map.put("ui-smoke", "web-ui");
        return map;
    }

    private static byte[] tarball(final String evaluation) {
        final Map<String, String> entries = new LinkedHashMap<>();
        entries.put("org-tests-abc/tests/generated/grading.yml", "schemaVersion: 1\n");
        if (evaluation != null) {
            entries.put("org-tests-abc/" + CompositionPlanReader.EVALUATION_PATH, evaluation);
        }
        return TestTarballs.tarGz(entries);
    }

    @Test
    @DisplayName("no evaluation file and no suite_to_component: a v1 job, no plan")
    void v1JobHasNoPlan() {
        assertThat(CompositionPlanReader.read(config(Map.of()), tarball(null))).isEmpty();
        assertThat(CompositionPlanReader.read(config(Map.of()), null)).isEmpty();
    }

    @Test
    @DisplayName("the evaluation file and suite_to_component build the plan the receive flow and manifest use")
    void bothInputsBuildThePlan() {
        final Optional<CompositionPlan> plan = CompositionPlanReader.read(config(tagged()), tarball(EVALUATION));

        assertThat(plan).isPresent();
        assertThat(plan.get().componentIds()).containsExactly("api-a", "web-ui");
        assertThat(plan.get().selectedComponentIds()).containsExactly("api-a", "web-ui");
        assertThat(plan.get().componentOf("ui-smoke")).contains("web-ui");
    }

    @Test
    @DisplayName("an evaluation file without suite_to_component fails closed, never graded as v1")
    void evaluationWithoutMapIsIncomplete() {
        assertViolation(config(Map.of()), tarball(EVALUATION), PlanViolation.COMPOSITION_INCOMPLETE);
    }

    @Test
    @DisplayName("suite_to_component without the evaluation file fails closed")
    void mapWithoutEvaluationIsIncomplete() {
        assertViolation(config(tagged()), tarball(null), PlanViolation.COMPOSITION_INCOMPLETE);
        assertViolation(config(tagged()), null, PlanViolation.COMPOSITION_INCOMPLETE);
    }

    @Test
    @DisplayName("an evaluation file that is not composition_version 2 or not well formed is refused")
    void malformedEvaluationIsRefused() {
        assertViolation(config(tagged()), tarball(EVALUATION.replace("\"composition_version\": 2",
                "\"composition_version\": 1")), PlanViolation.EVALUATION_INVALID);
        assertViolation(config(tagged()), tarball("{not json"), PlanViolation.EVALUATION_INVALID);
        assertViolation(config(tagged()), tarball("{\"composition_version\": 2, \"selected_components\": \"api-a\","
                + "\"components\": []}"), PlanViolation.EVALUATION_INVALID);
        assertViolation(config(tagged()), tarball("{\"composition_version\": 2, \"composition_version\": 2,"
                + "\"selected_components\": [\"api-a\"], \"components\": []}"), PlanViolation.EVALUATION_INVALID);
    }

    @Test
    @DisplayName("a suite tagged with a component the evaluation does not declare is refused by the plan rules")
    void unknownComponentIsRefusedByThePlan() {
        final Map<String, String> map = tagged();
        map.put("ui-smoke", "ghost-ui");

        assertViolation(config(map), tarball(EVALUATION), PlanViolation.SUITE_COMPONENT_UNKNOWN);
    }

    @Test
    @DisplayName("a component_id repeated in the evaluation is refused, never merged into one component")
    void repeatedEvaluationComponentIsRefused() {
        final String repeated = EVALUATION.replace("{\"component_id\": \"web-ui\", \"hidden_tests\": []}",
                "{\"component_id\": \"web-ui\", \"hidden_tests\": []}, {\"component_id\": \"api-a\"}");

        assertViolation(config(tagged()), tarball(repeated), PlanViolation.COMPONENT_DUPLICATE);
    }

    private static final String WITH_STACK = EVALUATION.replace("{\"component_id\": \"api-a\",",
            "{\"component_id\": \"api-a\", \"stack_id\": \"aspnet-core\",");

    @Test
    @DisplayName("the dispatch decides the stack of a component; a component without one has none")
    void dispatchStackReachesThePlan() {
        final CompositionPlan plan = CompositionPlanReader.read(config(tagged()), tarball(EVALUATION),
                Map.of("api-a", "aspnet-core")).orElseThrow();

        assertThat(plan.stackOf("api-a")).contains("aspnet-core");
        assertThat(plan.stackOf("web-ui")).isEmpty();
    }

    @Test
    @DisplayName("an evaluation stack_id equal to the dispatch one is only compared and accepted")
    void equalEvaluationStackIsAccepted() {
        final CompositionPlan plan = CompositionPlanReader.read(config(tagged()), tarball(WITH_STACK),
                Map.of("api-a", "aspnet-core")).orElseThrow();

        assertThat(plan.stackOf("api-a")).contains("aspnet-core");
    }

    @Test
    @DisplayName("an evaluation stack_id different from the dispatch one is refused with STACK_DISPATCH_MISMATCH")
    void differentEvaluationStackIsRefused() {
        assertViolation(config(tagged()), tarball(WITH_STACK), Map.of("api-a", "spring-boot"),
                PlanViolation.STACK_DISPATCH_MISMATCH);
    }

    @Test
    @DisplayName("an evaluation stack_id never decides: without a dispatch stack it is a mismatch")
    void evaluationStackWithoutDispatchIsRefused() {
        assertViolation(config(tagged()), tarball(WITH_STACK), Map.of(), PlanViolation.STACK_DISPATCH_MISMATCH);
        assertViolation(config(tagged()), tarball(WITH_STACK), Map.of("web-ui", "aspnet-core"),
                PlanViolation.STACK_DISPATCH_MISMATCH);
    }


    @Test
    @DisplayName("component_stacks on a v1 job (no map, no evaluation file) is refused, never graded as a console job")
    void stacksWithoutCompositionAreRefused() {
        assertViolation(config(Map.of()), tarball(null), Map.of("api-a", "aspnet-core"),
                PlanViolation.COMPOSITION_REQUIRED);
        assertThat(CompositionPlanReader.read(config(Map.of()), tarball(null), Map.of())).isEmpty();
    }
    @Test
    @DisplayName("no evaluation stack_id and no dispatch stacks build the plan of a job without stacks")
    void noStackIdMeansNoStacks() {
        final CompositionPlan plan = CompositionPlanReader.read(config(tagged()), tarball(EVALUATION)).orElseThrow();

        assertThat(plan.stackOf("api-a")).isEmpty();
        assertThat(plan.stackOf("web-ui")).isEmpty();
    }

    @Test
    @DisplayName("a dispatch stack outside the six ids is refused with STACK_UNKNOWN, never a console fallback")
    void unknownDispatchStackIsRefused() {
        for (final String bad : new String[] {"rails", "ASPNET-CORE", "aspnet-core ", ""}) {
            assertViolation(config(tagged()), tarball(EVALUATION), Map.of("api-a", bad), PlanViolation.STACK_UNKNOWN);
        }
    }

    @Test
    @DisplayName("a dispatch stack of a component the composition does not declare is a STACK_DISPATCH_MISMATCH")
    void dispatchStackOfUndeclaredComponentIsRefused() {
        assertViolation(config(tagged()), tarball(EVALUATION), Map.of("ghost", "aspnet-core"),
                PlanViolation.STACK_DISPATCH_MISMATCH);
    }

    @Test
    @DisplayName("an unknown evaluation stack_id is still STACK_UNKNOWN")
    void unknownEvaluationStackIsRefused() {
        assertViolation(config(tagged()), tarball(EVALUATION.replace("{\"component_id\": \"api-a\",",
                "{\"component_id\": \"api-a\", \"stack_id\": \"rails\",")), Map.of(), PlanViolation.STACK_UNKNOWN);
    }

    @Test
    @DisplayName("a stack_id that is not a string is an invalid evaluation")
    void nonTextualStackIdIsInvalid() {
        for (final String bad : new String[] {"1", "null", "[\"aspnet-core\"]", "{}"}) {
            assertViolation(config(tagged()), tarball(EVALUATION.replace("{\"component_id\": \"api-a\",",
                    "{\"component_id\": \"api-a\", \"stack_id\": " + bad + ",")), Map.of(),
                    PlanViolation.EVALUATION_INVALID);
        }
    }

    @Test
    @DisplayName("source_root and depends_on are read from the evaluation file when present")
    void sourceRootAndDependsOnAreRead() {
        final String evaluation = """
                {"composition_version": 2, "selected_components": ["api-a", "web-ui"],
                 "components": [
                   {"component_id": "api-a", "source_root": "backend/api-a", "depends_on": [], "hidden_tests": []},
                   {"component_id": "web-ui", "source_root": "frontend/web-ui", "depends_on": ["api-a"], "hidden_tests": []}
                 ]}
                """;

        final CompositionPlan plan = CompositionPlanReader.read(config(tagged()), tarball(evaluation)).orElseThrow();

        assertThat(plan.sourceRootOf("api-a")).isEqualTo("backend/api-a");
        assertThat(plan.dependenciesOf("api-a")).isEmpty();
        assertThat(plan.sourceRootOf("web-ui")).isEqualTo("frontend/web-ui");
        assertThat(plan.dependenciesOf("web-ui")).containsExactly("api-a");
    }

    @Test
    @DisplayName("components without source_root and depends_on use the default root and empty dependencies")
    void componentsWithoutSourceRootAndDependsOnUseDefaults() {
        final CompositionPlan plan = CompositionPlanReader.read(config(tagged()), tarball(EVALUATION)).orElseThrow();

        assertThat(plan.sourceRootOf("api-a")).isEqualTo(".");
        assertThat(plan.dependenciesOf("api-a")).isEmpty();
        assertThat(plan.sourceRootOf("web-ui")).isEqualTo(".");
        assertThat(plan.dependenciesOf("web-ui")).isEmpty();
    }

    @Test
    @DisplayName("a source_root that is not a string is an invalid evaluation")
    void nonTextualSourceRootIsInvalid() {
        for (final String bad : new String[] {"1", "null", "[\"backend/api-a\"]", "{}"}) {
            assertViolation(config(tagged()), tarball(EVALUATION.replace("{\"component_id\": \"api-a\",",
                    "{\"component_id\": \"api-a\", \"source_root\": " + bad + ",")),
                    PlanViolation.EVALUATION_INVALID);
        }
    }

    @Test
    @DisplayName("a depends_on that is not an array or contains non-strings is an invalid evaluation")
    void invalidDependsOnStructureIsInvalid() {
        for (final String bad : new String[] {"\"api-a\"", "1", "null", "{}", "[123]", "[null]", "[{}]"}) {
            assertViolation(config(tagged()), tarball(EVALUATION.replace("{\"component_id\": \"api-a\",",
                    "{\"component_id\": \"api-a\", \"depends_on\": " + bad + ",")),
                    PlanViolation.EVALUATION_INVALID);
        }
    }

    private static void assertViolation(final GradingConfig config, final byte[] tarball,
                                        final Map<String, String> dispatch, final PlanViolation expected) {
        assertThatThrownBy(() -> CompositionPlanReader.read(config, tarball, dispatch))
                .isInstanceOfSatisfying(InvalidCompositionPlanException.class,
                        ex -> assertThat(ex.violation()).isEqualTo(expected));
    }

    private static void assertViolation(final GradingConfig config, final byte[] tarball,
                                        final PlanViolation expected) {
        assertThatThrownBy(() -> CompositionPlanReader.read(config, tarball))
                .isInstanceOfSatisfying(InvalidCompositionPlanException.class,
                        ex -> assertThat(ex.violation()).isEqualTo(expected));
    }
}
