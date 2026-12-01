package ar.edu.utn.frc.tup.p4.agent.result;

import java.util.Objects;

/**
 * Output of the runner: evidence for the professor only, never scored (D9).
 *
 * @param stdout    standard output, maybe cut at the start
 * @param stderr    standard error, maybe cut at the start
 * @param truncated whether any stream was cut to fit the cap
 */
public record Evidence(String stdout, String stderr, boolean truncated) {

    /** Both streams are required, even when empty. */
    public Evidence {
        Objects.requireNonNull(stdout, "stdout");
        Objects.requireNonNull(stderr, "stderr");
    }
}
