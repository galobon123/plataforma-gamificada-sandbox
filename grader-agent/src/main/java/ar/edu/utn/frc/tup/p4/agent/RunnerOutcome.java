package ar.edu.utn.frc.tup.p4.agent;

/** How the runner's container ended; detected by the agent (HU-3.2-T3). */
public sealed interface RunnerOutcome {

    /** The agent stopped the container at the total time limit. */
    record TimedOut() implements RunnerOutcome {
    }

    /** The memory limit killed the container. */
    record OomKilled() implements RunnerOutcome {
    }

    /**
     * The runner exited by itself.
     *
     * @param exitCode 0 when it wrote results.json
     */
    record Exited(int exitCode) implements RunnerOutcome {
    }
}
