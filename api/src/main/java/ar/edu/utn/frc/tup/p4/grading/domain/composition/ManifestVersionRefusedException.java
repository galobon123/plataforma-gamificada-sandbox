package ar.edu.utn.frc.tup.p4.grading.domain.composition;

/**
 * The manifest of a job needs a version this agent or this deployment cannot take. The job stays unclaimed so a
 * capable agent can take it, and the refusal is never charged to the student.
 */
public class ManifestVersionRefusedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Why the claim was refused. */
    private final ClaimDecision refusalDecision;

    /**
     * @param refusal the refusing decision, never {@link ClaimDecision#CLAIM}
     */
    public ManifestVersionRefusedException(final ClaimDecision refusal) {
        super("Manifest version refused: " + refusal);
        this.refusalDecision = refusal;
    }

    /**
     * @return why the claim was refused
     */
    public ClaimDecision decision() {
        return refusalDecision;
    }
}
