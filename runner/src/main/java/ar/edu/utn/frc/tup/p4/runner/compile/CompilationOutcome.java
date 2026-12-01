package ar.edu.utn.frc.tup.p4.runner.compile;

import ar.edu.utn.frc.tup.p4.runner.result.CompilationStatus;
import java.util.Objects;

/**
 * How the single compilation of a run ended.
 *
 * <p>The difference that matters is whose fault it is. A student error (including a timeout) is a grade: the compilation is reported as
 * {@code FAILED} and no suite runs. A crash of the compiler is a failure of the platform and the student
 * must never pay for it, so it has no {@link CompilationStatus} and the runner ends with an error.
 *
 * @param kind        how it ended
 * @param diagnostics what the compiler printed, cut to a bounded size; raw evidence for the professor, never part of
 *                    {@code results.json}
 */
@SuppressWarnings("PMD.CommentSize")
public record CompilationOutcome(Kind kind, String diagnostics) {

    /** How the compilation ended. */
    public enum Kind {
        /** Student code and hidden tests compiled. */
        COMPILED,
        /** The compiler rejected the code, or there was nothing to compile: the student's fault. */
        STUDENT_ERROR,
        /** The compiler did not finish in time and was killed: the student's fault. */
        TIMED_OUT,
        /** The compiler died or was misused (a signal, a command line error): not the student's fault. */
        CRASHED
    }

    /**
     * Validates that both parts are present.
     */
    public CompilationOutcome {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(diagnostics, "diagnostics");
    }

    /**
     * The state of the compilation as {@code results.json} reports it.
     *
     * @return {@code OK} when it compiled, {@code FAILED} when the student's code was rejected or timed out
     * @throws IllegalStateException if the compilation failed for a reason that is not the student's
     */
    public CompilationStatus status() {
        return switch (kind) {
            case COMPILED -> CompilationStatus.OK;
            case STUDENT_ERROR, TIMED_OUT -> CompilationStatus.FAILED;
            case CRASHED -> throw new IllegalStateException(
                    "the compilation ended with " + kind + ", which is a failure of the runner and has no status");
        };
    }

    /**
     * Closed reason for compilation failure, reported in results.json.
     *
     * @return {@code "rejected"} for STUDENT_ERROR, {@code "timed_out"} for TIMED_OUT, {@code null} otherwise
     */
    public String reason() {
        return switch (kind) {
            case STUDENT_ERROR -> "rejected";
            case TIMED_OUT -> "timed_out";
            case COMPILED, CRASHED -> null;
        };
    }

    /**
     * Whether the runner must end with an error instead of reporting a result.
     *
     * @return {@code true} for a crash of the compiler
     */
    public boolean isInfrastructureFailure() {
        return kind == Kind.CRASHED;
    }
}
