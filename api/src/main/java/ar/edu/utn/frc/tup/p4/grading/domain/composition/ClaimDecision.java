package ar.edu.utn.frc.tup.p4.grading.domain.composition;

/**
 * Whether an agent may claim a job. A refused job stays unclaimed so a capable agent can take it, and no refusal
 * is a verdict about the student's solution.
 */
public enum ClaimDecision {
    /** The agent may claim the job. */
    CLAIM,
    /** The job needs manifest v2 and composition grading is not enabled in this deployment. */
    REFUSE_COMPOSITION_DISABLED,
    /** The job needs manifest v3 and per-component grading is not enabled in this deployment. */
    REFUSE_PER_COMPONENT_DISABLED,
    /** The job needs manifest v2 or v3 and the agent did not declare it. */
    REFUSE_AGENT_UNSUPPORTED,
    /** The job declares a manifest version this build does not know. */
    REFUSE_UNKNOWN_VERSION;

    /**
     * @return whether this may be charged to the student; always false
     */
    public boolean studentFault() {
        return false;
    }
}
