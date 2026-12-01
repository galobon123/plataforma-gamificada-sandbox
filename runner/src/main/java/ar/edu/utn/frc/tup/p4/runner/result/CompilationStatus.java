package ar.edu.utn.frc.tup.p4.runner.result;

/**
 * Outcome of the single compilation phase. A student program that does not compile is a grade, not an
 * infrastructure failure, so it is reported here and never as a runner error.
 */
@SuppressWarnings("PMD.CommentSize")
public enum CompilationStatus {
    /** Student code and tests compiled. */
    OK,
    /** Student code did not compile; no suite is executed. */
    FAILED
}
