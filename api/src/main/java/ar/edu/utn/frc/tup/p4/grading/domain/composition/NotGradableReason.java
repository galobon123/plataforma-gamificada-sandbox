package ar.edu.utn.frc.tup.p4.grading.domain.composition;

/**
 * Why a result cannot produce a grade yet. These are execution problems, not wrong solutions, so a result in
 * this state is never scored partially and never charged to the student.
 */
public enum NotGradableReason {
    /** The result does not say whether the code compiled. */
    COMPILATION_UNKNOWN,
    /** A suite of the plan did not report an execution state. */
    SUITE_NOT_EXECUTED,
    /** A suite of the plan ended in {@code ERROR}, which the runner contract keeps for runner failures. */
    SUITE_ERRORED;

    /**
     * @return whether this may be charged to the student; always false
     */
    public boolean studentFault() {
        return false;
    }
}
