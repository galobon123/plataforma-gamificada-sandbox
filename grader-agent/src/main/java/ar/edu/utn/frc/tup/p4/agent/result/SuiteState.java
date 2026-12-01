package ar.edu.utn.frc.tup.p4.agent.result;

/** How the execution of one suite ended. */
public enum SuiteState {
    /** The suite ran every test it discovered. */
    COMPLETED,
    /** The suite ran out of time. */
    TIMEOUT,
    /** The suite ran out of memory. */
    OOM,
    /** The suite failed as a whole. */
    ERROR
}
