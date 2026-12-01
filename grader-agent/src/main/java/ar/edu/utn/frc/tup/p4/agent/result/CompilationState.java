package ar.edu.utn.frc.tup.p4.agent.result;

/** Outcome of compiling the student's code with the hidden tests. */
public enum CompilationState {
    /** It compiled. */
    OK,
    /** It did not compile: a grade, not an infrastructure failure. */
    FAILED
}
