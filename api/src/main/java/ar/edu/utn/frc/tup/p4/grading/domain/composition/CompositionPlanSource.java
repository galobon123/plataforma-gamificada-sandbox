package ar.edu.utn.frc.tup.p4.grading.domain.composition;

import java.util.Optional;

/**
 * Where the receive flow finds the composition plan of a job. A job without a plan is a v1 job and keeps the v1 path
 * untouched; a job with a plan only accepts a v2 result that passes the strict check.
 */
public interface CompositionPlanSource {

    /**
     * @param jobId the grading job
     * @return the plan of the job, empty when the job is not a composition
     */
    Optional<CompositionPlan> planOf(long jobId);
}
