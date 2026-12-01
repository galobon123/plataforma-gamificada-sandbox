package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

/**
 * Projection record for counting grading jobs grouped by state (HU-2.3-T6).
 *
 * @param state the state name string
 * @param count the count of jobs in that state
 */
public record GradingJobStateCount(String state, long count) {
}
