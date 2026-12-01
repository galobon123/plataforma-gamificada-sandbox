package ar.edu.utn.frc.tup.p4.grading.domain.composition;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CompositionPlanTest {

    private static Map<String, String> suites(final String... pairs) {
        final Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return map;
    }

    private static void assertViolation(final Runnable action, final PlanViolation expected) {
        assertThatThrownBy(action::run)
                .isInstanceOf(InvalidCompositionPlanException.class)
                .extracting(e -> ((InvalidCompositionPlanException) e).violation())
                .isEqualTo(expected);
    }

    @Test
    @DisplayName("Only the selected components are graded; the rest are support")
    void selectedComponentsAreGradedAndTheRestSupport() {
        final CompositionPlan plan = CompositionPlan.of(
                List.of("api-a", "api-b", "web-ui"), List.of("api-a", "web-ui"),
                suites("a-basic", "api-a", "a-edge", "api-a", "ui-smoke", "web-ui"));

        assertThat(plan.isGraded("api-a")).isTrue();
        assertThat(plan.isGraded("web-ui")).isTrue();
        assertThat(plan.isGraded("api-b")).isFalse();
        assertThat(plan.suitesOf("api-a")).containsExactly("a-basic", "a-edge");
        assertThat(plan.suitesOf("api-b")).isEmpty();
        assertThat(plan.componentOf("ui-smoke")).contains("web-ui");
        assertThat(plan.componentOf("nope")).isEmpty();
    }

    @Test
    @DisplayName("There is no fixed cap on the number of components")
    void noHardcodedComponentCap() {
        final List<String> ids = IntStream.range(0, 12).mapToObj(i -> "comp-" + i).toList();
        final Map<String, String> map = new LinkedHashMap<>();
        ids.forEach(id -> map.put("s-" + id, id));

        assertThat(CompositionPlan.of(ids, ids, map).componentIds()).hasSize(12);
    }

    @Test
    @DisplayName("Support components need no suite and may not carry one")
    void supportComponentsCannotHaveSuites() {
        assertViolation(() -> CompositionPlan.of(List.of("api-a", "api-b"), List.of("api-a"),
                suites("a1", "api-a", "b1", "api-b")), PlanViolation.SUPPORT_COMPONENT_HAS_SUITE);
    }

    @Test
    @DisplayName("A selected component without any suite is permitted and grades 0")
    void selectedComponentNeedsASuite() {
        final CompositionPlan plan = CompositionPlan.of(List.of("api-a", "api-b"), List.of("api-a", "api-b"),
                suites("a1", "api-a"));
        assertThat(plan.isGraded("api-b")).isTrue();
        assertThat(plan.suitesOf("api-b")).isEmpty();
    }

    @Test
    @DisplayName("Selection must be non-empty, known and without repeats")
    void selectionRules() {
        assertViolation(() -> CompositionPlan.of(List.of("api-a"), List.of(), suites()),
                PlanViolation.SELECTION_EMPTY);
        assertViolation(() -> CompositionPlan.of(List.of("api-a"), List.of("api-z"), suites("a1", "api-a")),
                PlanViolation.SELECTION_UNKNOWN_COMPONENT);
        assertViolation(() -> CompositionPlan.of(List.of("api-a"), List.of("api-a", "api-a"), suites("a1", "api-a")),
                PlanViolation.SELECTION_DUPLICATE);
    }

    @Test
    @DisplayName("Component ids follow the Practical id format and are unique")
    void componentIdRules() {
        for (final String bad : new String[]{"A-api", "a", "-api", "api-", "api_a", "a".repeat(33), "../x", ""}) {
            assertViolation(() -> CompositionPlan.of(List.of(bad), List.of(bad), suites("s1", bad)),
                    PlanViolation.COMPONENT_ID_INVALID);
        }
        assertViolation(() -> CompositionPlan.of(List.of("api-a", "api-a"), List.of("api-a"), suites("s1", "api-a")),
                PlanViolation.COMPONENT_DUPLICATE);
    }

    @Test
    @DisplayName("A suite pointing at an unknown component is refused")
    void suiteMustReferenceKnownComponent() {
        assertViolation(() -> CompositionPlan.of(List.of("api-a"), List.of("api-a"),
                suites("a1", "api-a", "x1", "ghost")), PlanViolation.SUITE_COMPONENT_UNKNOWN);
    }

    @Test
    @DisplayName("Null inputs fail fast")
    void nullInputs() {
        assertThatThrownBy(() -> CompositionPlan.of(null, List.of(), suites()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CompositionPlan.of(List.of("api-a"), List.of("api-a"), suites("s1", "api-a"),
                Map.of(), null, Map.of()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CompositionPlan.of(List.of("api-a"), List.of("api-a"), suites("s1", "api-a"),
                Map.of(), Map.of(), null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("sourceRootOf and dependenciesOf return default values when not declared")
    void defaultSourceRootAndDependencies() {
        final CompositionPlan plan = CompositionPlan.of(
                List.of("api-a", "web-ui"), List.of("api-a", "web-ui"),
                suites("s1", "api-a", "s2", "web-ui"));

        assertThat(plan.sourceRootOf("api-a")).isEqualTo(".");
        assertThat(plan.sourceRootOf("web-ui")).isEqualTo(".");
        assertThat(plan.dependenciesOf("api-a")).isEmpty();
        assertThat(plan.dependenciesOf("web-ui")).isEmpty();
    }

    @Test
    @DisplayName("sourceRootOf returns declared source root, and '.' is a valid root")
    void declaredSourceRootsAreRetrieved() {
        final CompositionPlan plan = CompositionPlan.of(
                List.of("api-a", "web-ui"), List.of("api-a", "web-ui"),
                suites("s1", "api-a", "s2", "web-ui"),
                Map.of(),
                Map.of("api-a", "backend/api-a", "web-ui", "."),
                Map.of());

        assertThat(plan.sourceRootOf("api-a")).isEqualTo("backend/api-a");
        assertThat(plan.sourceRootOf("web-ui")).isEqualTo(".");
    }

    @Test
    @DisplayName("dependenciesOf returns declared dependencies in declaration order")
    void declaredDependenciesPreserveOrder() {
        final CompositionPlan plan = CompositionPlan.of(
                List.of("api-a", "api-b", "web-ui"), List.of("api-a", "web-ui"),
                suites("s1", "api-a", "s2", "web-ui"),
                Map.of(),
                Map.of(),
                Map.of("web-ui", List.of("api-b", "api-a")));

        assertThat(plan.dependenciesOf("web-ui")).containsExactly("api-b", "api-a");
        assertThat(plan.dependenciesOf("api-a")).isEmpty();
    }

    @Test
    @DisplayName("Invalid source roots are refused with SOURCE_ROOT_INVALID")
    void invalidSourceRootsAreRefused() {
        for (final String bad : new String[]{"../escape", "/leading/slash", "has/../dotdot", "has/./dot", "trailing/", ""}) {
            assertViolation(() -> CompositionPlan.of(
                    List.of("api-a"), List.of("api-a"),
                    suites("s1", "api-a"),
                    Map.of(),
                    Map.of("api-a", bad),
                    Map.of()), PlanViolation.SOURCE_ROOT_INVALID);
        }
    }

    @Test
    @DisplayName("An unknown componentId in sourceRoots is refused with SOURCE_ROOT_INVALID")
    void unknownComponentInSourceRootsIsRefused() {
        assertViolation(() -> CompositionPlan.of(
                List.of("api-a"), List.of("api-a"),
                suites("s1", "api-a"),
                Map.of(),
                Map.of("ghost", "backend/ghost"),
                Map.of()), PlanViolation.SOURCE_ROOT_INVALID);
    }

    @Test
    @DisplayName("An unknown component in dependsOn is refused with DEPENDENCY_UNKNOWN")
    void unknownComponentInDependsOnIsRefused() {
        assertViolation(() -> CompositionPlan.of(
                List.of("api-a"), List.of("api-a"),
                suites("s1", "api-a"),
                Map.of(),
                Map.of(),
                Map.of("ghost", List.of("api-a"))), PlanViolation.DEPENDENCY_UNKNOWN);

        assertViolation(() -> CompositionPlan.of(
                List.of("api-a"), List.of("api-a"),
                suites("s1", "api-a"),
                Map.of(),
                Map.of(),
                Map.of("api-a", List.of("ghost"))), PlanViolation.DEPENDENCY_UNKNOWN);
    }

    @Test
    @DisplayName("A component depending on itself is refused with DEPENDENCY_SELF")
    void selfDependencyIsRefused() {
        assertViolation(() -> CompositionPlan.of(
                List.of("api-a"), List.of("api-a"),
                suites("s1", "api-a"),
                Map.of(),
                Map.of(),
                Map.of("api-a", List.of("api-a"))), PlanViolation.DEPENDENCY_SELF);
    }

    @Test
    @DisplayName("A dependency to another declared component (support or selected) is valid")
    void dependencyToDeclaredComponentIsValid() {
        final CompositionPlan plan = CompositionPlan.of(
                List.of("api-a", "db-seed"), List.of("api-a"),
                suites("s1", "api-a"),
                Map.of(),
                Map.of(),
                Map.of("api-a", List.of("db-seed")));

        assertThat(plan.dependenciesOf("api-a")).containsExactly("db-seed");
        assertThat(plan.isGraded("db-seed")).isFalse();
    }
}
