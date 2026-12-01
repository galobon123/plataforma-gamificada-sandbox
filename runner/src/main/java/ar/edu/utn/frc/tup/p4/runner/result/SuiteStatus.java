package ar.edu.utn.frc.tup.p4.runner.result;

/**
 * How the execution of one suite ended. It says nothing about whether the tests passed.
 */
@SuppressWarnings("PMD.CommentSize")
public enum SuiteStatus {
    /** The suite's JVM ran to the end and reported that it finished. */
    COMPLETED,
    /** The suite exceeded its own time limit and was killed. */
    TIMEOUT,
    /** The suite's JVM ran out of memory. */
    OOM,
    /** The JVM ended without reporting that it finished, its output was unreadable or a whole class failed. */
    ERROR
}
