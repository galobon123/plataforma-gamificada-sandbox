package ar.edu.utn.frc.tup.p4.grading.domain.scoring;

/**
 * State of student code compilation.
 */
public enum CompilationState {

    /** Code compiled successfully. */
    OK,

    /** Code failed compilation. */
    FAILED;

    /**
     * Checks if compilation was successful.
     *
     * @return true if status is OK, false otherwise
     */
    public boolean isOk() {
        return this == OK;
    }
}
