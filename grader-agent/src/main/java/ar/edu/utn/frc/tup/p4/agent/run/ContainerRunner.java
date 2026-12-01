package ar.edu.utn.frc.tup.p4.agent.run;

/** Runs the runner image once; lets the flow be tested without Docker. */
public interface ContainerRunner {

    /**
     * Runs the runner; the container is gone when this returns or throws.
     *
     * @param job      what to run
     * @param stdinTar tar of the hidden tests
     * @return the outcome and the tail of the output
     * @throws RunException if the image is not acceptable or the daemon fails
     */
    RunnerRun run(RunnerJob job, byte[] stdinTar) throws RunException;

    /**
     * Runs an image behind the layer 1 supervisor; the container is gone when this returns or throws. A runner that
     * only knows the Java runner can leave this out: it answers that the kind of job is not supported.
     *
     * @param job   what to run
     * @param stdin nonce, runner script and bundle, as {@link SupervisedStdin} frames them
     * @return the outcome and the output, which holds the envelope
     * @throws RunException if the image is not acceptable, the daemon fails or the runner does not support it
     */
    default RunnerRun runSupervised(SupervisedJob job, byte[] stdin) throws RunException {
        throw new RunException("this runner does not run images behind the supervisor");
    }
}
