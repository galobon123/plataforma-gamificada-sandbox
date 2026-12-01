package ar.edu.utn.frc.tup.p4.grading.domain.composition;

/**
 * Reasons a {@link CompositionPlan} is refused.
 */
public enum PlanViolation {

    /** A component id does not match the shared id format. */
    COMPONENT_ID_INVALID,

    /** The same component id is declared twice. */
    COMPONENT_DUPLICATE,

    /** The professor selected no component to evaluate. */
    SELECTION_EMPTY,

    /** The selection names a component that is not declared. */
    SELECTION_UNKNOWN_COMPONENT,

    /** The selection names a component twice. */
    SELECTION_DUPLICATE,

    /** A suite is attached to a component that is not declared. */
    SUITE_COMPONENT_UNKNOWN,

    /** A suite is attached to a component that was not selected (support). */
    SUPPORT_COMPONENT_HAS_SUITE,

    /** The plan suites are not exactly the suites of grading.yml or of the score. */
    SUITES_DO_NOT_MATCH_CONFIG,

    /** Only one of the two persisted inputs ({@code suite_to_component}, the evaluation file) is present. */
    COMPOSITION_INCOMPLETE,

    /** {@code tests/composition-evaluation.json} is not a readable {@code composition_version: 2} document. */
    EVALUATION_INVALID,

    /** A component declares a {@code stack_id} that the web stack contract does not list. */
    STACK_UNKNOWN,

    /**
     * The stack the dispatch declares for a component differs from the one of the evaluation file, or the dispatch
     * names a component the composition does not declare.
     */
    STACK_DISPATCH_MISMATCH,

    /** The dispatch declares component stacks for a job that has no composition (a v1 job). */
    COMPOSITION_REQUIRED,

    /** A selected component declares a stack that another grading profile runs. */
    STACK_PROFILE_MISMATCH,

    /** The service stacks of the job cannot be run: several services, a service mixed with other components. */
    SERVICE_STACK_UNAVAILABLE,

    /** A component's {@code source_root} is not a safe relative path. */
    SOURCE_ROOT_INVALID,

    /**
     * A v2 job grades every selected component in one container, from one project folder, but its selected
     * components declare different {@code source_root}s (or some declare one and the others do not).
     */
    SOURCE_ROOTS_DIVERGE,

    /** A component's {@code depends_on} names a component that is not declared. */
    DEPENDENCY_UNKNOWN,

    /** A component's {@code depends_on} names itself. */
    DEPENDENCY_SELF,

    /** The composition selects more components than {@code sandbox.composition.max-graded-components} allows. */
    COMPONENT_LIMIT_EXCEEDED,

    /** A selected component's declared stack names a {@code grading_profile} the live catalog does not have. */
    STACK_PROFILE_UNAVAILABLE
}
