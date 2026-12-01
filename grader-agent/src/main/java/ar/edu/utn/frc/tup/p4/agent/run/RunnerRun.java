package ar.edu.utn.frc.tup.p4.agent.run;

import ar.edu.utn.frc.tup.p4.agent.RunnerOutcome;
import ar.edu.utn.frc.tup.p4.agent.result.Evidence;
import java.util.Objects;

/**
 * What one container run left behind.
 *
 * @param outcome  how the container ended
 * @param evidence the tail of its output, for the professor only
 */
public record RunnerRun(RunnerOutcome outcome, Evidence evidence) {

    /** Both parts are required. */
    public RunnerRun {
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(evidence, "evidence");
    }
}
