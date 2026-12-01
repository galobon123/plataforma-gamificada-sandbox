package ar.edu.utn.frc.tup.p4.agent.result;

/** How the whole grading job ended (D13). */
public enum JobStatus {
    /** The runner finished and reported every suite. */
    COMPLETED,
    /** The agent stopped the container at the total time limit. */
    TIMEOUT,
    /** The container was killed by the memory limit. */
    OOM,
    /** Our failure, never a zero grade. */
    INFRA_ERROR
}
