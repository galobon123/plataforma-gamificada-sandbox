package ar.edu.utn.frc.tup.p4.grading.domain.composition;

import ar.edu.utn.frc.tup.p4.grading.domain.config.ComponentIdFormat;
import ar.edu.utn.frc.tup.p4.shared.TestsScope;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What a composition grades: the declared components, the ones the professor selected (the rest are support)
 * and the component each suite belongs to. Points, scoring and visibility stay in the grading configuration;
 * the plan only correlates suites with components.
 */
// This is the single place every composition invariant is checked (component ids, selection, suites, source
// roots, dependencies, component limit); splitting those small, cohesive private validators into separate
// classes would scatter one domain's rules across files for no real gain (low ATFD: it reaches into its own
// fields, not foreign data).
@SuppressWarnings("PMD.GodClass")
public final class CompositionPlan {

    /** Compiled once; same format as the dispatch's {@code tests_path} ({@link TestsScope#TESTS_PATH_PATTERN}). */
    private static final Pattern SOURCE_ROOT_PATTERN = Pattern.compile(TestsScope.TESTS_PATH_PATTERN);

    /** Declared component ids, in declaration order. */
    private final List<String> declaredIds;

    /** Selected (graded) component ids. */
    private final Set<String> selected;

    /** Suite id to component id, in declaration order. */
    private final Map<String, String> suiteComponents;

    /** Component id to the web stack it declared; only components that declared one. */
    private final Map<String, String> stacks;

    /**
     * Component id to the relative path of its project inside the student's repository; only components that
     * declared one other than the default (the repository root).
     */
    private final Map<String, String> sourceRoots;

    /**
     * Component id to the ids it declares as {@code depends_on}; only components that declared at least one. Not
     * used to decide execution order or grading in this delivery (#725): components never call each other, so a
     * dependency's failure never affects its dependent. Kept only so a future cross-component delivery does not
     * need another manifest version.
     */
    private final Map<String, List<String>> dependencies;

    private CompositionPlan(final List<String> ids, final Set<String> graded, final Map<String, String> suites,
                            final Map<String, String> componentStacks, final Map<String, String> roots,
                            final Map<String, List<String>> dependsOn) {
        this.declaredIds = List.copyOf(ids);
        this.selected = Collections.unmodifiableSet(new LinkedHashSet<>(graded));
        this.suiteComponents = Collections.unmodifiableMap(new LinkedHashMap<>(suites));
        this.stacks = Collections.unmodifiableMap(new LinkedHashMap<>(componentStacks));
        this.sourceRoots = Collections.unmodifiableMap(new LinkedHashMap<>(roots));
        this.dependencies = Collections.unmodifiableMap(new LinkedHashMap<>(dependsOn));
    }

    /**
     * Builds a plan, refusing any broken invariant.
     *
     * @param declaredComponentIds every component of the composition
     * @param selectedComponentIds the components the professor chose to evaluate
     * @param suiteToComponent suite id to the component it belongs to
     * @return the validated plan
     * @throws InvalidCompositionPlanException when an invariant is broken
     */
    public static CompositionPlan of(final Collection<String> declaredComponentIds,
                                     final Collection<String> selectedComponentIds,
                                     final Map<String, String> suiteToComponent) {
        return of(declaredComponentIds, selectedComponentIds, suiteToComponent, Map.of());
    }

    /**
     * Builds a plan that also records the web stack each component declared. The stack ids are carried as given;
     * deciding what they mean is the job of the web stack policy.
     *
     * @param declaredComponentIds every component of the composition
     * @param selectedComponentIds the components the professor chose to evaluate
     * @param suiteToComponent suite id to the component it belongs to
     * @param componentStacks component id to its declared stack id, only for the components that declared one
     * @return the validated plan
     * @throws InvalidCompositionPlanException when an invariant is broken
     */
    public static CompositionPlan of(final Collection<String> declaredComponentIds,
                                     final Collection<String> selectedComponentIds,
                                     final Map<String, String> suiteToComponent,
                                     final Map<String, String> componentStacks) {
        return of(declaredComponentIds, selectedComponentIds, suiteToComponent, componentStacks, Map.of(), Map.of());
    }

    /**
     * Builds a plan that also records, per component, the root of its project inside the student's repository and
     * the other components it declares as {@code depends_on}. Neither is used to decide execution order or grading
     * in this delivery (#725): components never call each other, so these are carried only so that a future
     * cross-component delivery does not need another manifest version.
     *
     * @param declaredComponentIds every component of the composition
     * @param selectedComponentIds the components the professor chose to evaluate
     * @param suiteToComponent suite id to the component it belongs to
     * @param componentStacks component id to its declared stack id, only for the components that declared one
     * @param sourceRoots component id to the relative path of its project, only for the components that declared
     *                    one other than the repository root
     * @param dependsOn component id to the ids it depends on, only for the components that declared at least one
     * @return the validated plan
     * @throws InvalidCompositionPlanException when an invariant is broken
     */
    public static CompositionPlan of(final Collection<String> declaredComponentIds,
                                     final Collection<String> selectedComponentIds,
                                     final Map<String, String> suiteToComponent,
                                     final Map<String, String> componentStacks,
                                     final Map<String, String> sourceRoots,
                                     final Map<String, List<String>> dependsOn) {
        Objects.requireNonNull(componentStacks, "componentStacks must not be null");
        Objects.requireNonNull(declaredComponentIds, "declaredComponentIds must not be null");
        Objects.requireNonNull(selectedComponentIds, "selectedComponentIds must not be null");
        Objects.requireNonNull(suiteToComponent, "suiteToComponent must not be null");
        Objects.requireNonNull(sourceRoots, "sourceRoots must not be null");
        Objects.requireNonNull(dependsOn, "dependsOn must not be null");

        final Set<String> declared = new LinkedHashSet<>();
        for (final String id : declaredComponentIds) {
            if (!ComponentIdFormat.matches(id)) {
                throw new InvalidCompositionPlanException(PlanViolation.COMPONENT_ID_INVALID);
            }
            if (!declared.add(id)) {
                throw new InvalidCompositionPlanException(PlanViolation.COMPONENT_DUPLICATE);
            }
        }
        final Set<String> graded = checkSelection(declared, selectedComponentIds);
        checkSuites(declared, graded, suiteToComponent);
        checkSourceRoots(declared, sourceRoots);
        checkDependencies(declared, dependsOn);
        return new CompositionPlan(new ArrayList<>(declaredComponentIds), graded, suiteToComponent, componentStacks,
                sourceRoots, dependsOn);
    }

    private static Set<String> checkSelection(final Set<String> declared, final Collection<String> chosen) {
        if (chosen.isEmpty()) {
            throw new InvalidCompositionPlanException(PlanViolation.SELECTION_EMPTY);
        }
        final Set<String> graded = new LinkedHashSet<>();
        for (final String id : chosen) {
            if (!declared.contains(id)) {
                throw new InvalidCompositionPlanException(PlanViolation.SELECTION_UNKNOWN_COMPONENT);
            }
            if (!graded.add(id)) {
                throw new InvalidCompositionPlanException(PlanViolation.SELECTION_DUPLICATE);
            }
        }
        return graded;
    }

    private static void checkSuites(final Set<String> declared, final Set<String> graded,
                                    final Map<String, String> suiteToComponent) {
        for (final String component : suiteToComponent.values()) {
            if (!declared.contains(component)) {
                throw new InvalidCompositionPlanException(PlanViolation.SUITE_COMPONENT_UNKNOWN);
            }
            if (!graded.contains(component)) {
                throw new InvalidCompositionPlanException(PlanViolation.SUPPORT_COMPONENT_HAS_SUITE);
            }
        }
    }

    private static void checkSourceRoots(final Set<String> declared, final Map<String, String> sourceRoots) {
        for (final Map.Entry<String, String> entry : sourceRoots.entrySet()) {
            if (!declared.contains(entry.getKey())) {
                throw new InvalidCompositionPlanException(PlanViolation.SOURCE_ROOT_INVALID);
            }
            final String root = entry.getValue();
            if (root == null || !(".".equals(root) || SOURCE_ROOT_PATTERN.matcher(root).matches())) {
                throw new InvalidCompositionPlanException(PlanViolation.SOURCE_ROOT_INVALID);
            }
        }
    }

    private static void checkDependencies(final Set<String> declared, final Map<String, List<String>> dependsOn) {
        for (final Map.Entry<String, List<String>> entry : dependsOn.entrySet()) {
            if (!declared.contains(entry.getKey())) {
                throw new InvalidCompositionPlanException(PlanViolation.DEPENDENCY_UNKNOWN);
            }
            for (final String dependency : entry.getValue()) {
                if (!declared.contains(dependency)) {
                    throw new InvalidCompositionPlanException(PlanViolation.DEPENDENCY_UNKNOWN);
                }
                if (dependency.equals(entry.getKey())) {
                    throw new InvalidCompositionPlanException(PlanViolation.DEPENDENCY_SELF);
                }
            }
        }
    }

    /**
     * @return declared component ids, in declaration order
     */
    public List<String> componentIds() {
        return declaredIds;
    }

    /**
     * @return the selected (graded) component ids, in selection order
     */
    public List<String> selectedComponentIds() {
        return List.copyOf(selected);
    }

    /**
     * @param componentId a component id
     * @return whether the professor selected it for evaluation
     */
    public boolean isGraded(final String componentId) {
        return selected.contains(componentId);
    }

    /**
     * @param suiteId a suite id
     * @return the component the suite belongs to, if the suite is part of the plan
     */
    public Optional<String> componentOf(final String suiteId) {
        return Optional.ofNullable(suiteComponents.get(suiteId));
    }

    /**
     * @param componentId a component id
     * @return the ids of its suites, in declaration order (empty for a support component)
     */
    public List<String> suitesOf(final String componentId) {
        return suiteComponents.entrySet().stream()
                .filter(e -> e.getValue().equals(componentId))
                .map(Map.Entry::getKey)
                .toList();
    }

    /**
     * @return every suite id of the plan
     */
    public Set<String> suiteIds() {
        return suiteComponents.keySet();
    }

    /**
     * @param componentId a component id
     * @return the web stack id the component declared, empty when it declared none
     */
    public Optional<String> stackOf(final String componentId) {
        return Optional.ofNullable(stacks.get(componentId));
    }

    /**
     * @param componentId a component id
     * @return the declared relative path of its project inside the student's repository, or empty when none was
     *         declared
     */
    public Optional<String> declaredSourceRootOf(final String componentId) {
        return Optional.ofNullable(sourceRoots.get(componentId));
    }

    /**
     * @param componentId a component id
     * @return the relative path of its project inside the student's repository, {@code "."} (the repository root)
     *         when it declared none
     */
    public String sourceRootOf(final String componentId) {
        return sourceRoots.getOrDefault(componentId, ".");
    }

    /**
     * The one project folder of a job that grades every selected component in the same container (a v2 job).
     * The selected components must agree on it: when they do not, no folder is right for all of them, so the plan
     * is refused instead of picking one.
     *
     * @return the source root shared by every selected component, {@code "."} for the repository root
     * @throws InvalidCompositionPlanException with {@link PlanViolation#SOURCE_ROOTS_DIVERGE} when they disagree
     */
    public String sharedSourceRoot() {
        // A plan always selects at least one component (checkSelection), so the first one exists.
        final String shared = sourceRootOf(selected.iterator().next());
        for (final String componentId : selected) {
            if (!shared.equals(sourceRootOf(componentId))) {
                throw new InvalidCompositionPlanException(PlanViolation.SOURCE_ROOTS_DIVERGE);
            }
        }
        return shared;
    }

    /**
     * @param componentId a component id
     * @return the ids it declares as {@code depends_on}, in declaration order, empty when it declared none. Not
     *         used to decide execution order or grading in this delivery (#725).
     */
    public List<String> dependenciesOf(final String componentId) {
        return dependencies.getOrDefault(componentId, List.of());
    }
}
