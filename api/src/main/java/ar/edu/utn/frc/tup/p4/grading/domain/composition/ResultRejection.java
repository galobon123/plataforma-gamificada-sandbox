package ar.edu.utn.frc.tup.p4.grading.domain.composition;

/**
 * Why a result cannot be scored against a composition plan. A rejected result is never scored partially and
 * is never charged to the student: it points at the agent, the contract or the infrastructure.
 */
public enum ResultRejection {

    /** The result does not declare result schema version 2. */
    UNSUPPORTED_RESULT_VERSION,

    /** A suite of the plan is absent from the result. */
    SUITE_MISSING,

    /** The result carries a suite the plan does not know. */
    SUITE_UNEXPECTED,

    /** The result repeats a suite. */
    SUITE_DUPLICATED,

    /** A suite names a different component than the plan, or none. */
    COMPONENT_MISMATCH;

    /**
     * @return whether this rejection may be charged to the student; always false
     */
    public boolean studentFault() {
        return false;
    }
}
