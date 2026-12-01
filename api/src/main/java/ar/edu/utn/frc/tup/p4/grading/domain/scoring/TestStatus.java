package ar.edu.utn.frc.tup.p4.grading.domain.scoring;

/**
 * Execution status of an individual test method.
 */
public enum TestStatus {

    /** Test execution passed all assertions. */
    PASSED,

    /** Test assertion failed. */
    FAILED,

    /** Unexpected exception occurred during test execution. */
    ERROR,

    /** Test was skipped or aborted. */
    SKIPPED,

    /** Test was selected or discovered but did not run. */
    NOT_RUN;

    /**
     * Checks if this status represents a successfully passed test.
     *
     * @return true if status is PASSED, false otherwise
     */
    public boolean isPassed() {
        return this == PASSED;
    }

    /**
     * Checks if this status counts as a failure of the test: an assertion
     * failure or an unexpected error. A skipped or not-run test is not a failure.
     *
     * @return true if status is FAILED or ERROR, false otherwise
     */
    public boolean isFailure() {
        return this == FAILED || this == ERROR;
    }
}
