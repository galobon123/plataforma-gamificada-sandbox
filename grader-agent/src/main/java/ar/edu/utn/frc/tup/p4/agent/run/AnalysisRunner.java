package ar.edu.utn.frc.tup.p4.agent.run;

/** Runs the analysis image once; lets the analysis be tested without Docker. */
public interface AnalysisRunner {

    /**
     * Runs the analysis; the container is gone when this returns or throws.
     *
     * @param job what to run
     * @return the outcome and the tail of the output
     * @throws RunException if the image is not acceptable or the daemon fails
     */
    RunnerRun runAnalysis(AnalysisJob job) throws RunException;
}
