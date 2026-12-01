package ar.edu.utn.frc.tup.p4.grading.domain.scoring;

import java.util.Objects;

/**
 * Compilation outcome of the student submission.
 *
 * @param status compilation status
 */
public record Compilation(CompilationState status) {

    /**
     * Compact constructor validating non-null status.
     */
    public Compilation {
        Objects.requireNonNull(status, "status must not be null");
    }

    /**
     * Factory method for successful compilation.
     *
     * @return successful compilation
     */
    public static Compilation ok() {
        return new Compilation(CompilationState.OK);
    }

    /**
     * Factory method for failed compilation.
     *
     * @return failed compilation
     */
    public static Compilation failed() {
        return new Compilation(CompilationState.FAILED);
    }

    /**
     * Checks whether compilation succeeded.
     *
     * @return true if status is OK
     */
    public boolean isOk() {
        return status.isOk();
    }
}
