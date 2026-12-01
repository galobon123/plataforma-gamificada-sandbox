package ar.edu.utn.frc.tup.p4.grading.domain.composition;

/**
 * Raised when a composition plan breaks an invariant. The message never repeats user content.
 */
public class InvalidCompositionPlanException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Why the plan was refused. */
    private final PlanViolation reason;

    /**
     * @param newViolation why the plan was refused
     */
    public InvalidCompositionPlanException(final PlanViolation newViolation) {
        super("composition plan refused: " + newViolation);
        this.reason = newViolation;
    }

    /**
     * @param newViolation the broken invariant
     * @param cause why the input could not be read
     */
    public InvalidCompositionPlanException(final PlanViolation newViolation, final Throwable cause) {
        super("composition plan refused: " + newViolation, cause);
        this.reason = newViolation;
    }

    /**
     * @return why the plan was refused
     */
    public PlanViolation violation() {
        return reason;
    }
}
