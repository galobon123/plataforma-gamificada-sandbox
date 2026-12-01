package ar.edu.utn.frc.tup.p4.grading.domain.scoring;

/**
 * Execution state of a test suite runner process.
 */
public enum SuiteState {

    /** Suite ran to completion. */
    COMPLETED,

    /** Suite timed out. */
    TIMEOUT,

    /** Suite was terminated due to out-of-memory. */
    OOM,

    /** Suite terminated abnormally with an error. */
    ERROR
}
