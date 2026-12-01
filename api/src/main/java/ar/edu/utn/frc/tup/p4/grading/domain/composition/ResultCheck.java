package ar.edu.utn.frc.tup.p4.grading.domain.composition;

/**
 * Outcome of checking a v2 result against a plan.
 *
 * @param rejection why the result is refused, null when accepted
 */
public record ResultCheck(ResultRejection rejection) {

    /**
     * @return whether the result may go on to scoring
     */
    public boolean accepted() {
        return rejection == null;
    }
}
